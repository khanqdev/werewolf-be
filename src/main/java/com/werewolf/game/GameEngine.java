package com.werewolf.game;

import com.werewolf.common.error.ApiException;
import com.werewolf.game.GameState.Player;
import com.werewolf.room.Role;
import com.werewolf.room.RoomSettings;
import com.werewolf.room.RoomSettings.RoleDealing;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * Luật chơi thuần (ADR-0008): không Spring, không Redis. Nhận trạng thái + hành động, sửa trạng thái và ghi sự kiện
 * vào {@link Outbox}. Luật ở docs/GAME_RULES.md; số mục §x trong comment trỏ về file đó.
 */
final class GameEngine {

	static final int ROLE_PICK_SECONDS = 30;
	static final int ROLE_REVEAL_SECONDS = 10;
	static final int WITCH_SECONDS = 20;
	static final int ANNOUNCE_SECONDS = 8;
	static final int HUNTER_SECONDS = 15;
	static final int NIGHT_STEP_SECONDS = 15;
	static final int HUNTER_CALL_SECONDS = 5;
	/** Thứ tự quản trò gọi vai ban đêm (§3.0); WEREWOLF là cả bầy Sói (kể cả Sói nguyền), CURSED_WOLF là bước nguyền riêng. */
	static final List<Role> NIGHT_STEPS = List.of(Role.WEREWOLF, Role.MINION, Role.CURSED_WOLF, Role.SEER, Role.WITCH, Role.HUNTER,
			Role.BODYGUARD, Role.SILENCER);
	static final int VOTE_RESULT_SECONDS = 8;
	static final int ENDED_SECONDS = 15;
	static final int TEXT_MAX = 200;

	record Seat(UUID id, String displayName) {}

	private final Clock clock;
	private final Random random;

	GameEngine(Clock clock, Random random) {
		this.clock = clock;
		this.random = random;
	}

	// ---------------------------------------------------------------- bắt đầu (§2)

	GameState create(String roomCode, List<Seat> seats, UUID narratorId, UUID hostId, RoomSettings settings, Outbox out) {
		var g = new GameState();
		g.setGameId(UUID.randomUUID());
		g.setRoomCode(roomCode);
		g.setHostId(hostId);
		g.setNarratorId(narratorId);
		g.setSettings(settings);
		for (int i = 0; i < seats.size(); i++) {
			var p = new Player();
			p.setId(seats.get(i).id());
			p.setDisplayName(seats.get(i).displayName());
			p.setSeat(i + 1);
			g.getPlayers().add(p);
		}
		var deck = new ArrayList<Role>();
		settings.roleCounts().forEach((role, n) -> deck.addAll(Collections.nCopies(n, role)));
		Collections.shuffle(deck, random);

		var counts = new EnumMap<Role, Integer>(Role.class);
		settings.roleCounts().forEach((r, n) -> { if (n > 0) counts.put(r, n); });
		out.pub("GAME_STARTED", new GameStarted(g.getGameId(), new NarratorInfo(narratorId == null ? "AUTO" : "PLAYER", narratorId),
				g.getPlayers().stream().map(p -> new SeatView(p.getId(), p.getDisplayName(), p.getSeat())).toList(), counts));
		out.narrate("GAME_STARTED", "Ván mới bắt đầu. Chúc mọi người may mắn!", Map.of());

		if (settings.roleDealing() == RoleDealing.PICK) {
			g.setDeck(deck);
			enter(g, Phase.ROLE_PICK, ROLE_PICK_SECONDS, out);
			out.pub("ROLE_PICK_STARTED", new RolePickStarted(deck.size(), g.getEndsAt()));
			out.narrate("PICK_CARD", "Mỗi người hãy chọn một lá bài úp để nhận vai.", Map.of());
		} else {
			for (int i = 0; i < deck.size(); i++) {
				var p = g.getPlayers().get(i);
				p.setRole(deck.get(i));
				out.user(p.getId(), "ROLE_ASSIGNED", new RoleAssigned(p.getRole(), null));
			}
			enterRoleReveal(g, out);
		}
		return g;
	}

	// ---------------------------------------------------------------- hành động của người chơi

	void handle(GameState g, UUID actor, GameAction a, Outbox out) {
		if (a == null || a.type() == null) throw bad("ACTION_NOT_ALLOWED", "Missing action type");
		switch (a.type()) {
			case "PICK_CARD" -> pickCard(g, actor, a.index(), out);
			case "NIGHT_TARGET" -> nightTarget(g, actor, a.targetId(), out);
			case "CURSE" -> curse(g, actor, Boolean.TRUE.equals(a.enabled()), out);
			case "WITCH_ACTION" -> witch(g, actor, Boolean.TRUE.equals(a.heal()), a.poisonTargetId(), out);
			case "HUNTER_SHOT" -> hunterShot(g, actor, a.targetId(), out);
			case "VOTE" -> vote(g, actor, a.targetId(), out);
			case "WOLF_CHAT" -> wolfChat(g, actor, a.text(), out);
			case "SKIP_DISCUSSION" -> skipDiscussion(g, actor, out);
			case "ADVANCE_PHASE" -> {
				if (!actor.equals(g.getNarratorId())) throw bad("NOT_NARRATOR", "Only the narrator can advance phases");
				advance(g, out);
			}
			default -> throw bad("ACTION_NOT_ALLOWED", "Unknown action " + a.type());
		}
	}

	private void pickCard(GameState g, UUID actor, Integer index, Outbox out) {
		requirePhase(g, Phase.ROLE_PICK);
		var p = g.player(actor).filter(x -> !x.isLeft()).orElseThrow(() -> bad("ACTION_NOT_ALLOWED", "Not a player"));
		if (p.getRole() != null) throw bad("ALREADY_PICKED", "You already have a card");
		if (index == null || index < 0 || index >= g.getDeck().size()) throw bad("INVALID_TARGET", "No such card");
		if (g.getCardOwners().containsKey(index)) throw bad("CARD_TAKEN", "Card already taken");
		takeCard(g, p, index, false, out);
		if (g.getPlayers().stream().filter(x -> !x.isLeft()).allMatch(x -> x.getRole() != null)) advance(g, out);
	}

	private void takeCard(GameState g, Player p, int index, boolean auto, Outbox out) {
		g.getCardOwners().put(index, p.getId());
		p.setRole(g.getDeck().get(index));
		out.pub("CARD_PICKED", new CardPicked(index, p.getId(), auto));
		out.user(p.getId(), "ROLE_ASSIGNED", new RoleAssigned(p.getRole(), null));
	}

	private void nightTarget(GameState g, UUID actor, UUID target, Outbox out) {
		requirePhase(g, Phase.NIGHT);
		var p = alivePlayer(g, actor);
		var role = p.getRole();
		requireStep(g, role);
		if (target != null) {
			var t = g.player(target).filter(Player::isAlive).orElseThrow(() -> bad("INVALID_TARGET", "Target must be alive"));
			switch (role) {
				case WEREWOLF, CURSED_WOLF -> {
					if (t.getRole().wolfSide) throw bad("INVALID_TARGET", "Wolves cannot bite a wolf");
				}
				case SEER -> {
					if (target.equals(actor)) throw bad("INVALID_TARGET", "Cannot check yourself");
				}
				case BODYGUARD -> {
					if (target.equals(g.getBodyguardLast())) throw bad("INVALID_TARGET", "Cannot protect the same player twice in a row");
				}
				case SILENCER -> {
					if (target.equals(actor) || target.equals(g.getSilencerLast())) throw bad("INVALID_TARGET", "Invalid silence target");
				}
				default -> throw bad("ACTION_NOT_ALLOWED", "Your role has no night action");
			}
		} else if (!List.of(Role.WEREWOLF, Role.CURSED_WOLF, Role.SEER, Role.BODYGUARD, Role.SILENCER).contains(role)) {
			throw bad("ACTION_NOT_ALLOWED", "Your role has no night action");
		}
		var before = role.wolfSide ? wolfCounts(g) : null;
		g.getNightChoices().put(actor, target);
		g.getNightActed().add(actor);
		if (role.wolfSide) markWolfCounts(g, before);
		out.user(actor, "ACTION_ACK", new ActionAck("NIGHT_TARGET", target));
		if (role.wolfSide) out.users(g.aliveWolves(), "WOLF_TARGETS", wolfTargets(g));
	}

	private void curse(GameState g, UUID actor, boolean enabled, Outbox out) {
		requirePhase(g, Phase.NIGHT);
		var p = alivePlayer(g, actor);
		if (p.getRole() != Role.CURSED_WOLF) throw bad("ACTION_NOT_ALLOWED", "Only the Cursed Wolf can curse");
		if (g.getNightStep() != Role.CURSED_WOLF) throw bad("ACTION_NOT_ALLOWED", "Not your turn tonight");
		if (g.isCurseUsed()) throw bad("ACTION_NOT_ALLOWED", "Curse already used");
		g.setCurseIntent(enabled);
		g.setCurseDecided(true);
		out.user(actor, "ACTION_ACK", new ActionAck("CURSE", null));
	}

	private void witch(GameState g, UUID actor, boolean heal, UUID poison, Outbox out) {
		requirePhase(g, Phase.NIGHT_WITCH);
		var p = alivePlayer(g, actor);
		if (p.getRole() != Role.WITCH) throw bad("ACTION_NOT_ALLOWED", "Only the Witch acts now");
		if (g.isWitchActed()) throw bad("ACTION_NOT_ALLOWED", "Already decided tonight");
		if (heal && (g.isHealUsed() || g.getBitten() == null)) throw bad("ACTION_NOT_ALLOWED", "Cannot heal now");
		if (poison != null) {
			if (g.isPoisonUsed()) throw bad("ACTION_NOT_ALLOWED", "Poison already used");
			if (poison.equals(actor) || g.player(poison).filter(Player::isAlive).isEmpty()) {
				throw bad("INVALID_TARGET", "Invalid poison target");
			}
		}
		g.setWitchHeal(heal);
		g.setWitchPoison(poison);
		g.setWitchActed(true);
		out.user(actor, "ACTION_ACK", new ActionAck("WITCH_ACTION", poison));
	}

	private void hunterShot(GameState g, UUID actor, UUID target, Outbox out) {
		requirePhase(g, Phase.HUNTER_SHOT);
		if (!actor.equals(g.getHunter())) throw bad("ACTION_NOT_ALLOWED", "Not your shot");
		if (target != null && g.player(target).filter(Player::isAlive).isEmpty()) throw bad("INVALID_TARGET", "Target must be alive");
		g.setHunterTarget(target);
		out.user(actor, "ACTION_ACK", new ActionAck("HUNTER_SHOT", target));
		advance(g, out);
	}

	private void vote(GameState g, UUID actor, UUID target, Outbox out) {
		requirePhase(g, Phase.DAY_VOTE);
		alivePlayer(g, actor);
		if (actor.equals(g.getSilencedToday())) throw bad("PLAYER_SILENCED", "You are silenced today");
		if (target != null && g.player(target).filter(Player::isAlive).isEmpty()) throw bad("INVALID_TARGET", "Target must be alive");
		if (target == null) g.getVotes().remove(actor);
		else g.getVotes().put(actor, target);
		g.getVoted().add(actor);
		out.user(actor, "ACTION_ACK", new ActionAck("VOTE", target));
		out.pub("VOTE_PROGRESS", new VoteProgress(g.getVoted().size(), g.alive().size()));
		out.pub("VOTE_TARGETS", voteTargets(g));
		if (g.getVoted().containsAll(eligibleVoters(g))) advance(g, out);
	}

	private void wolfChat(GameState g, UUID actor, String text, Outbox out) {
		if (g.getPhase() != Phase.NIGHT && g.getPhase() != Phase.NIGHT_WITCH) throw bad("PHASE_MISMATCH", "Wolves talk at night");
		var p = alivePlayer(g, actor);
		if (!p.getRole().wolfSide) throw bad("ACTION_NOT_ALLOWED", "Wolves only");
		var msg = new ChatLine(UUID.randomUUID(), actor, cleanText(text));
		out.users(g.aliveWolves(), "WOLF_CHAT", msg);
		out.viewers("WOLF_CHAT", msg);
	}

	private void skipDiscussion(GameState g, UUID actor, Outbox out) {
		requirePhase(g, Phase.DAY_DISCUSSION);
		boolean allowed = g.getNarratorId() == null ? actor.equals(g.getHostId()) : actor.equals(g.getNarratorId());
		if (!allowed) throw bad("NOT_HOST", "Only the host or narrator can skip");
		if (actor.equals(g.getSilencedToday())) throw bad("PLAYER_SILENCED", "You are silenced today");
		advance(g, out);
	}

	/** Chat chữ trong ván (§4.1). {@code spectator}: thành viên khán giả của phòng. */
	void chat(GameState g, UUID actor, String text, String channel, boolean spectator, Outbox out) {
		var clean = cleanText(text);
		var p = g.player(actor);
		boolean narrator = actor.equals(g.getNarratorId());
		if (actor.equals(g.getSilencedToday()) && g.getPhase().isDay()) throw bad("CHAT_NOT_ALLOWED", "You are silenced today");
		if ("SPECTATOR".equals(channel)) {
			boolean ghost = spectator || narrator || p.map(x -> !x.isAlive()).orElse(false);
			if (!ghost) throw bad("CHAT_NOT_ALLOWED", "Spectator channel is for spectators and the dead");
			out.ghosts("SPECTATOR_CHAT", new ChatLine(UUID.randomUUID(), actor, clean));
			return;
		}
		requireRoomTalk(g, actor, spectator);
		out.pub("CHAT_MESSAGE", new ChatLine(UUID.randomUUID(), actor, clean));
	}

	/** Ai được nói ở kênh chung (§4.1): hết ván thì mọi người; ban ngày người sống không bị câm, quản trò. */
	private void requireRoomTalk(GameState g, UUID actor, boolean spectator) {
		boolean narrator = actor.equals(g.getNarratorId());
		boolean allowed = g.getPhase() == Phase.ENDED
				|| (g.getPhase().isDay() && !spectator && (narrator || g.player(actor).map(Player::isAlive).orElse(false)));
		if (!allowed) throw bad("CHAT_NOT_ALLOWED", "You cannot chat now");
	}

	/** Thả emoji: cùng quyền với chat chung, để không lộ ai thức ban đêm. */
	void react(GameState g, UUID actor, String emoji, boolean spectator, Outbox out) {
		if (actor.equals(g.getSilencedToday()) && g.getPhase().isDay()) throw bad("CHAT_NOT_ALLOWED", "You are silenced today");
		requireRoomTalk(g, actor, spectator);
		out.pub("REACTION", new Reaction(actor, emoji));
	}

	/** Chủ phòng đổi quản trò giữa ván (RoomService đã kiểm quyền và đổi cờ khán giả). */
	void changeNarrator(GameState g, UUID newId, Outbox out) {
		var old = g.getNarratorId();
		g.setNarratorId(newId);
		out.pub("NARRATOR_CHANGED", new NarratorChanged(newId, old));
		out.narrate("NARRATOR_CHANGED", newId == null ? "Hệ thống sẽ dẫn tiếp ván này." : "Ván này đã có quản trò mới.", Map.of());
	}

	/** Người chơi rời phòng giữa ván (§4): coi như chết, giấu vai, không được bắn nếu là Thợ săn. */
	void onLeave(GameState g, UUID userId, UUID newHostId, Outbox out) {
		if (newHostId != null) g.setHostId(newHostId);
		if (userId.equals(g.getNarratorId())) {
			g.setNarratorId(null);
			out.narrate("NARRATOR_LEFT", "Quản trò đã rời phòng, hệ thống sẽ dẫn tiếp.", Map.of());
			return;
		}
		g.player(userId).ifPresent(p -> {
			p.setLeft(true);
			if (g.getPhase() == Phase.ROLE_PICK) return; // chết khi vào ROLE_REVEAL (§2.1)
			if (p.isAlive()) {
				var before = wolfCounts(g);
				kill(g, p, false);
				markWolfCounts(g, before);
				out.pub("PLAYER_DIED", new PlayerDied(p.getId(), "LEFT", null));
			}
			if (userId.equals(g.getHunter()) && g.getPhase() == Phase.HUNTER_SHOT) advance(g, out);
		});
	}

	// ---------------------------------------------------------------- chuyển pha (§3)

	/** Kết thúc pha hiện tại (hết giờ, đủ người hành động, hoặc quản trò bấm). ENDED do GameService đóng. */
	void advance(GameState g, Outbox out) {
		switch (g.getPhase()) {
			case ROLE_PICK -> {
				var free = new ArrayList<Integer>();
				for (int i = 0; i < g.getDeck().size(); i++) if (!g.getCardOwners().containsKey(i)) free.add(i);
				Collections.shuffle(free, random);
				var it = free.iterator();
				for (var p : g.getPlayers()) if (p.getRole() == null) takeCard(g, p, it.next(), true, out);
				enterRoleReveal(g, out);
			}
			case ROLE_REVEAL -> startNight(g, out);
			case NIGHT -> {
				if (g.getNightStep() == Role.WEREWOLF) g.setBitten(wolfTarget(g));
				nextNightStep(g, out);
			}
			case NIGHT_WITCH -> nextNightStep(g, out);
			case DAY_ANNOUNCE -> afterDeaths(g, Phase.DAY_DISCUSSION, out);
			case HUNTER_SHOT -> {
				var target = g.getHunterTarget();
				var shooter = g.getHunter();
				g.setHunter(null);
				g.setHunterTarget(null);
				if (target != null) {
					g.player(target).filter(Player::isAlive).ifPresent(t -> {
						kill(g, t, true);
						out.pub("PLAYER_DIED", new PlayerDied(t.getId(), "SHOT", shooter));
						out.narrate("HUNTER_SHOT", "Thợ săn đã bắn " + t.getDisplayName() + ".", Map.of("playerId", t.getId()));
					});
				}
				afterDeaths(g, g.getAfterHunter(), out);
			}
			case DAY_DISCUSSION -> {
				enter(g, Phase.DAY_VOTE, g.getSettings().voteSeconds(), out);
				out.narrate("VOTE_START", "Đến giờ bỏ phiếu.", Map.of());
			}
			case DAY_VOTE -> tallyVotes(g, out);
			case VOTE_RESULT -> afterDeaths(g, Phase.NIGHT, out);
			case ENDED -> { }
		}
	}

	private void enterRoleReveal(GameState g, Outbox out) {
		enter(g, Phase.ROLE_REVEAL, ROLE_REVEAL_SECONDS, out);
		for (var p : g.getPlayers()) {
			if (p.isLeft() && p.isAlive()) {
				kill(g, p, false);
				out.pub("PLAYER_DIED", new PlayerDied(p.getId(), "LEFT", null));
			}
		}
		g.setMinionKnows(g.aliveWolves());
		sendRoles(g, g.getPlayers(), out);
		out.narrate("ROLES_REVEALED", "Mọi người đã có vai. Hãy giữ bí mật!", Map.of());
	}

	/** ROLE_ASSIGNED đầy đủ: phe Sói có danh sách đồng bọn (§2.2). */
	private void sendRoles(GameState g, List<Player> to, Outbox out) {
		var wolves = g.aliveWolves();
		for (var p : to) {
			if (!p.isAlive()) continue;
			var mates = p.getRole().wolfSide ? wolves.stream().filter(w -> !w.equals(p.getId())).toList()
					: p.getRole() == Role.MINION ? g.getMinionKnows() : null;
			out.user(p.getId(), "ROLE_ASSIGNED", new RoleAssigned(p.getRole(), mates));
		}
	}

	private void startNight(GameState g, Outbox out) {
		g.setDay(g.getDay() + 1);
		g.getNightChoices().clear();
		g.getNightActed().clear();
		g.getWolfReached().clear();
		g.setCurseIntent(false);
		g.setCurseDecided(false);
		g.setBitten(null);
		g.setWitchActed(false);
		g.setWitchHeal(false);
		g.setWitchPoison(null);
		g.setSilencedToday(null);
		g.getVotes().clear();
		g.getVoted().clear();
		g.setNightStep(null);
		out.narrate("NIGHT_FALLS", "Đêm thứ " + g.getDay() + " buông xuống. Mọi người nhắm mắt.", Map.of("day", g.getDay()));
		nextNightStep(g, out);
	}

	/** Khép bước hiện tại ("nhắm mắt") rồi gọi vai kế tiếp có trong ván; hết vai thì giải quyết đêm. */
	private void nextNightStep(GameState g, Outbox out) {
		var prev = g.getNightStep();
		if (prev != null) out.narrate("NIGHT_SLEEP", callName(prev) + " nhắm mắt.", Map.of("role", prev));
		for (int i = prev == null ? 0 : NIGHT_STEPS.indexOf(prev) + 1; i < NIGHT_STEPS.size(); i++) {
			var step = NIGHT_STEPS.get(i);
			boolean called = step == Role.WEREWOLF || g.getSettings().roleCounts().getOrDefault(step, 0) > 0; // theo bộ bài gốc, không lộ vai bị nguyền
			if (step == Role.MINION && g.getDay() > 1) called = false; // Kẻ phản bội chỉ được gọi ở đêm 1
			if (called) {
				enterNightStep(g, step, out);
				return;
			}
		}
		g.setNightStep(null);
		resolveNight(g, out);
	}

	/** Vai chết vẫn được gọi (chạy hết giờ) để không lộ ai còn sống. */
	private void enterNightStep(GameState g, Role step, Outbox out) {
		g.setNightStep(step);
		int seconds = switch (step) {
			case WEREWOLF -> g.getSettings().nightSeconds();
			case WITCH -> WITCH_SECONDS;
			case HUNTER, MINION -> HUNTER_CALL_SECONDS;
			default -> NIGHT_STEP_SECONDS;
		};
		enter(g, step == Role.WITCH ? Phase.NIGHT_WITCH : Phase.NIGHT, seconds, step, out);
		out.narrate("NIGHT_WAKE", callName(step) + " thức dậy.", Map.of("role", step));
		for (var p : g.alive()) {
			if (!actsIn(p.getRole(), step)) continue;
			out.narrateTo(List.of(p.getId()), true, step.name() + "_PROMPT", prompt(step), Map.of());
			if (step == Role.HUNTER || step == Role.MINION) continue; // không có hành động ban đêm
			if (step == Role.CURSED_WOLF && g.isCurseUsed()) continue;
			var c = switch (p.getRole()) {
				case CURSED_WOLF -> step == Role.CURSED_WOLF ? constraints("curseAvailable", true) : constraints();
				case BODYGUARD -> constraints("cannotProtect", g.getBodyguardLast());
				case SILENCER -> constraints("cannotSilence", g.getSilencerLast());
				case WITCH -> constraints("bittenId", g.getBitten(), "potions", new Potions(!g.isHealUsed(), !g.isPoisonUsed()));
				default -> constraints();
			};
			out.user(p.getId(), "NIGHT_ACTION_REQUIRED", new ActionRequired(p.getRole(), step == Role.CURSED_WOLF ? List.of() : candidates(g, p.getId()), g.getEndsAt(), c));
		}
	}

	/** Bước chọn mục tiêu của một vai (Sói nguyền cắn cùng bầy Sói; bước nguyền của họ là CURSED_WOLF riêng). */
	private static Role stepOf(Role role) {
		return role == Role.CURSED_WOLF ? Role.WEREWOLF : role;
	}

	/** Vai này được gọi ở bước {@code step}. */
	private static boolean actsIn(Role role, Role step) {
		return stepOf(role) == step || role == step;
	}

	private static void requireStep(GameState g, Role role) {
		if (stepOf(role) != g.getNightStep()) throw bad("ACTION_NOT_ALLOWED", "Not your turn tonight");
	}

	private static String callName(Role step) {
		return switch (step) {
			case SEER -> "Tiên tri";
			case BODYGUARD -> "Bảo vệ";
			case SILENCER -> "Pháp sư câm lặng";
			case HUNTER -> "Thợ săn";
			case WITCH -> "Phù thủy";
			case MINION -> "Kẻ phản bội";
			case CURSED_WOLF -> "Sói nguyền";
			default -> "Sói";
		};
	}

	private static String prompt(Role step) {
		return switch (step) {
			case SEER -> "Tiên tri, hãy chọn một người để soi.";
			case BODYGUARD -> "Bảo vệ, hãy chọn một người để che chở đêm nay.";
			case SILENCER -> "Pháp sư câm lặng, hãy chọn một người để câm lặng suốt ngày mai.";
			case HUNTER -> "Thợ săn, đêm nay bạn không cần làm gì. Hãy giữ im lặng.";
			case MINION -> "Kẻ phản bội, hãy nhìn xem ai là Sói. Bạn không cần làm gì.";
			case CURSED_WOLF -> "Sói nguyền, bạn có muốn nguyền người bầy vừa chọn không?";
			case WITCH -> "Phù thủy, hãy quyết định dùng bình cứu hay bình độc.";
			default -> "Sói, hãy cùng chọn một người để cắn.";
		};
	}

	/** §3.1 bước 1: phiếu cuối của mỗi Sói còn sống; nhiều nhất bị cắn, hoà thì ai đạt mức đó sớm hơn; không ai chọn → không cắn. */
	private UUID wolfTarget(GameState g) {
		var counts = wolfCounts(g);
		int max = counts.values().stream().max(Integer::compare).orElse(0);
		return counts.entrySet().stream().filter(e -> e.getValue() == max)
				.min(java.util.Comparator.comparingLong(e -> reachedAt(g, e.getKey(), max)))
				.map(Map.Entry::getKey).orElse(null);
	}

	private Map<UUID, Integer> wolfCounts(GameState g) {
		var counts = new HashMap<UUID, Integer>();
		for (var w : g.aliveWolves()) {
			var t = g.getNightChoices().get(w);
			if (t != null && g.player(t).filter(Player::isAlive).isPresent()) counts.merge(t, 1, Integer::sum);
		}
		return counts;
	}

	/** Lên mức k thì ghi thời điểm mới; tụt xuống thì giữ thời điểm đã đạt các mức thấp hơn (vẫn liên tục ở đó). */
	private void markWolfCounts(GameState g, Map<UUID, Integer> before) {
		var after = wolfCounts(g);
		g.setWolfTick(g.getWolfTick() + 1);
		var touched = new java.util.HashSet<>(before.keySet());
		touched.addAll(after.keySet());
		for (var t : touched) {
			int n = after.getOrDefault(t, 0);
			var times = g.getWolfReached().computeIfAbsent(t, k -> new ArrayList<>());
			while (times.size() > n) times.removeLast();
			while (times.size() < n) times.add(g.getWolfTick());
			if (times.isEmpty()) g.getWolfReached().remove(t);
		}
	}

	private static long reachedAt(GameState g, UUID target, int level) {
		var times = g.getWolfReached().get(target);
		return times == null || times.size() < level ? Long.MAX_VALUE : times.get(level - 1);
	}

	/** §3.1 bước 2–7. */
	private void resolveNight(GameState g, Outbox out) {
		var bitten = g.getBitten();
		var guard = choiceOf(g, Role.BODYGUARD);
		var seer = g.getPlayers().stream().filter(p -> p.isAlive() && p.getRole() == Role.SEER).findFirst();
		var silencerTarget = choiceOf(g, Role.SILENCER);
		if (g.isWitchHeal()) g.setHealUsed(true);
		if (g.getWitchPoison() != null) g.setPoisonUsed(true);

		var dying = new ArrayList<Player>();
		Player converted = null;
		if (bitten != null && !bitten.equals(guard) && !g.isWitchHeal()) {
			var victim = g.player(bitten).orElseThrow();
			if (g.isCurseIntent() && !g.isCurseUsed() && g.aliveWith(Role.CURSED_WOLF).isPresent()) {
				victim.setRole(Role.WEREWOLF);
				g.setCurseUsed(true);
				converted = victim;
			} else {
				dying.add(victim);
			}
		}
		if (g.getWitchPoison() != null) {
			g.player(g.getWitchPoison()).filter(p -> !dying.contains(p)).ifPresent(dying::add);
		}
		seer.ifPresent(s -> {
			var target = g.getNightChoices().get(s.getId());
			if (target == null) return;
			var check = new GameState.SeerCheck(target, g.player(target).orElseThrow().getRole().wolfSide);
			g.getSeerHistory().add(check);
			out.user(s.getId(), "SEER_RESULT", check);
		});
		// "đêm ngay trước": bỏ lượt (null) thì đêm sau không bị giới hạn
		if (g.aliveWith(Role.BODYGUARD).isPresent()) g.setBodyguardLast(guard);
		if (g.aliveWith(Role.SILENCER).isPresent()) g.setSilencerLast(silencerTarget);

		var deaths = new ArrayList<DeathView>();
		for (var p : dying) {
			kill(g, p, true);
			deaths.add(new DeathView(p.getId()));
		}
		g.setSilencedToday(silencerTarget != null && g.player(silencerTarget).map(Player::isAlive).orElse(false) ? silencerTarget : null);

		enter(g, Phase.DAY_ANNOUNCE, ANNOUNCE_SECONDS, out);
		out.pub("NIGHT_RESULT", new NightResult(g.getDay(), deaths));
		if (deaths.isEmpty()) {
			out.narrate("DAY_BREAKS_NO_DEATH", "Trời sáng. Đêm qua không ai chết.", Map.of("day", g.getDay()));
		} else {
			var names = String.join(", ", dying.stream().map(Player::getDisplayName).toList());
			out.narrate("DAY_BREAKS", "Trời sáng. Đêm qua " + names + " đã chết.", Map.of("day", g.getDay()));
		}
		if (g.getSilencedToday() != null) { // chỉ người đó và quản trò/khán giả được biết (§1)
			var silenced = g.getSilencedToday();
			out.narrateTo(List.of(silenced), false, "SILENCED", "Bạn bị câm lặng suốt ngày hôm nay.", Map.of("playerId", silenced));
			out.narrateViewers("SILENCED", g.player(silenced).orElseThrow().getDisplayName() + " bị câm lặng hôm nay.", Map.of("playerId", silenced));
		}
		if (converted != null) sendRoles(g, g.alive().stream().filter(p -> p.getRole().wolfSide).toList(), out);
	}

	private void tallyVotes(GameState g, Outbox out) {
		var counts = new HashMap<UUID, Integer>();
		var voters = new HashMap<UUID, List<UUID>>();
		g.getVotes().forEach((voter, target) -> {
			counts.merge(target, 1, Integer::sum);
			voters.computeIfAbsent(target, k -> new ArrayList<>()).add(voter);
		});
		int blank = g.getVoted().size() - g.getVotes().size();
		var eliminatedId = topUnique(counts, blank);
		int top = counts.values().stream().max(Integer::compare).orElse(0);
		boolean tied = top > 0 && counts.values().stream().filter(v -> v == top).count() > 1;
		var tally = counts.entrySet().stream().sorted(Map.Entry.<UUID, Integer>comparingByValue().reversed())
				.map(e -> new TallyRow(e.getKey(), e.getValue(), voters.get(e.getKey()))).toList();
		DeathView eliminated = null;
		if (eliminatedId != null) {
			var p = g.player(eliminatedId).orElseThrow();
			kill(g, p, true);
			eliminated = new DeathView(p.getId());
		}
		enter(g, Phase.VOTE_RESULT, VOTE_RESULT_SECONDS, out);
		out.pub("VOTE_RESULT", new VoteResult(g.getDay(), tally, blank, eliminated));
		out.narrate(eliminated == null ? "VOTE_NONE" : "VOTE_ELIMINATED",
				eliminated == null ? (tied ? "Hoà phiếu, không ai bị treo cổ hôm nay." : "Không ai bị treo cổ hôm nay.") : g.player(eliminatedId).orElseThrow().getDisplayName() + " bị dân làng treo cổ.",
				eliminated == null ? Map.of() : Map.of("playerId", eliminatedId));
	}

	/** Sau mỗi lượt chết: Thợ săn bắn trước, rồi mới xét thắng thua (§3.1, §3.3). */
	private void afterDeaths(GameState g, Phase next, Outbox out) {
		if (!g.getHunterQueue().isEmpty()) {
			var h = g.getHunterQueue().removeFirst();
			g.setHunter(h);
			g.setAfterHunter(next);
			enter(g, Phase.HUNTER_SHOT, HUNTER_SECONDS, out);
			out.narrate("HUNTER_TURN", "Thợ săn được bắn một người trước khi chết.", Map.of("playerId", h));
			out.user(h, "NIGHT_ACTION_REQUIRED", new ActionRequired(Role.HUNTER, candidates(g, h), g.getEndsAt(), constraints()));
			return;
		}
		var winner = winner(g);
		if (winner != null) {
			end(g, winner, out);
		} else if (next == Phase.NIGHT) {
			startNight(g, out);
		} else {
			enter(g, Phase.DAY_DISCUSSION, g.getSettings().discussionSeconds(), out);
			out.narrate("DISCUSSION", "Mọi người thảo luận xem ai là Sói.", Map.of());
		}
	}

	/** §3.3: không còn Sói → Dân thắng; Sói ≥ người còn lại → Sói thắng. */
	static String winner(GameState g) {
		long wolves = g.aliveWolves().size();
		long others = g.alive().size() - wolves;
		if (wolves == 0) return "VILLAGERS";
		if (wolves >= others) return "WEREWOLVES";
		return null;
	}

	private void end(GameState g, String winner, Outbox out) {
		g.setWinner(winner);
		g.getPlayers().forEach(p -> p.setRevealedRole(p.getRole()));
		enter(g, Phase.ENDED, ENDED_SECONDS, out);
		out.pub("GAME_ENDED", new GameEnded(winner,
				g.getPlayers().stream().map(p -> new RoleView(p.getId(), p.getRole(), p.isAlive())).toList()));
		out.narrate("GAME_OVER", "VILLAGERS".equals(winner) ? "Dân làng chiến thắng!" : "Phe Sói chiến thắng!",
				Map.of("winner", winner));
	}

	private void kill(GameState g, Player p, boolean canShoot) {
		p.setAlive(false);
		// Thợ săn bị câm trong ngày thì không bắn được (§1)
		if (canShoot && p.getRole() == Role.HUNTER && !p.getId().equals(g.getSilencedToday())) g.getHunterQueue().add(p.getId());
	}

	private void enter(GameState g, Phase phase, int seconds, Outbox out) {
		enter(g, phase, seconds, null, out);
	}

	private void enter(GameState g, Phase phase, int seconds, Role step, Outbox out) {
		g.setPhase(phase);
		g.setEndsAt(Instant.now(clock).plusSeconds(seconds));
		g.setVersion(g.getVersion() + 1);
		out.pub("PHASE_CHANGED", new PhaseChanged(phase, g.getDay(), g.getEndsAt(), step));
	}

	// ---------------------------------------------------------------- góc nhìn

	/** NARRATOR_VIEW / SPECTATOR_VIEW: toàn bộ vai và lựa chọn ban đêm. */
	FullView fullView(GameState g, boolean spectator) {
		var choices = g.getNightChoices().entrySet().stream()
				// Tiên tri soi ai chỉ quản trò là người được biết; khán giả không (Kam 09/12).
				.filter(e -> !spectator || g.player(e.getKey()).map(Player::getRole).orElse(null) != Role.SEER)
				.map(e -> new NightChoiceView(e.getKey(), g.player(e.getKey()).map(Player::getRole).orElse(null), e.getValue()))
				.toList();
		return new FullView(g.getPlayers().stream().map(p -> new RoleView(p.getId(), p.getRole(), p.isAlive())).toList(),
				choices, g.getSilencedToday(), g.getBitten(), g.isCurseIntent());
	}

	/** Phần {@code game} của ROOM_SNAPSHOT, chỉ chứa những gì người này được biết (WEBSOCKET.md). */
	Map<String, Object> snapshot(GameState g, UUID userId, boolean spectator) {
		var me = g.player(userId);
		boolean narrator = userId.equals(g.getNarratorId());
		var view = new LinkedHashMap<String, Object>();
		view.put("gameId", g.getGameId());
		view.put("phase", g.getPhase());
		view.put("day", g.getDay());
		view.put("endsAt", g.getEndsAt());
		view.put("step", g.getNightStep());
		view.put("narrator", new NarratorInfo(g.getNarratorId() == null ? "AUTO" : "PLAYER", g.getNarratorId()));
		view.put("players", g.getPlayers().stream()
				.map(p -> new PlayerView(p.getId(), p.getDisplayName(), p.getSeat(), p.isAlive(), p.getRevealedRole())).toList());
		var mine = new LinkedHashMap<String, Object>();
		mine.put("role", me.map(Player::getRole).orElse(null));
		mine.put("alive", me.map(Player::isAlive).orElse(false));
		mine.put("isNarrator", narrator);
		mine.put("isSpectator", spectator);
		mine.put("silenced", userId.equals(g.getSilencedToday()));
		me.filter(p -> p.getRole() != null && p.getRole().wolfSide && p.isAlive() && g.getPhase() != Phase.ROLE_PICK)
				.ifPresent(p -> mine.put("teammates", g.aliveWolves().stream().filter(w -> !w.equals(userId)).toList()));
		if (g.getPhase() == Phase.NIGHT && g.getNightActed().contains(userId)) mine.put("currentChoice", g.getNightChoices().get(userId));
		if (g.getPhase() == Phase.DAY_VOTE && g.getVoted().contains(userId)) mine.put("currentChoice", g.getVotes().get(userId));
		me.filter(p -> p.getRole() == Role.SEER).ifPresent(p -> mine.put("seerHistory", g.getSeerHistory()));
		me.filter(p -> p.getRole() == Role.MINION && g.getPhase() != Phase.ROLE_PICK).ifPresent(p -> mine.put("teammates", g.getMinionKnows()));
		if (g.getPhase() == Phase.ROLE_PICK) {
			var cards = new ArrayList<CardView>();
			for (int i = 0; i < g.getDeck().size(); i++) {
				var owner = g.getCardOwners().get(i);
				cards.add(new CardView(i, owner != null, userId.equals(owner)));
			}
			mine.put("cards", cards);
		}
		view.put("me", mine);
		if (g.getPhase() == Phase.DAY_VOTE) {
			view.put("votes", new VoteProgress(g.getVoted().size(), g.alive().size()));
			view.put("voteTargets", voteTargets(g).votes());
		}
		return view;
	}

	/** Lựa chọn hiện tại của từng Sói còn sống (§3.1 bước 1). */
	WolfTargets wolfTargets(GameState g) {
		return new WolfTargets(g.aliveWolves().stream().filter(g.getNightChoices()::containsKey)
				.map(w -> new WolfChoice(w, g.getNightChoices().get(w))).toList());
	}

	/** Phiếu hiện tại công khai (§3.2), theo thứ tự ghế; targetId null = phiếu trắng. */
	VoteTargets voteTargets(GameState g) {
		return new VoteTargets(g.getPlayers().stream().map(Player::getId).filter(g.getVoted()::contains)
				.map(v -> new VoteChoice(v, g.getVotes().get(v))).toList());
	}

	List<UUID> deadPlayers(GameState g) {
		return g.getPlayers().stream().filter(p -> !p.isAlive() && !p.isLeft()).map(Player::getId).toList();
	}

	// ---------------------------------------------------------------- tiện ích

	private List<UUID> eligibleVoters(GameState g) {
		return g.alive().stream().map(Player::getId).filter(id -> !id.equals(g.getSilencedToday())).toList();
	}

	private List<UUID> candidates(GameState g, UUID self) {
		return g.alive().stream().map(Player::getId).filter(id -> !id.equals(self)).toList();
	}

	private UUID choiceOf(GameState g, Role role) {
		return g.getPlayers().stream().filter(p -> p.getRole() == role && g.getNightActed().contains(p.getId()))
				.map(p -> g.getNightChoices().get(p.getId())).filter(Objects::nonNull).findFirst().orElse(null);
	}

	/** Người được nhiều nhất, phải hơn hẳn mọi người khác và hơn {@code floor} (số phiếu trắng). */
	private static UUID topUnique(Map<UUID, Integer> counts, int floor) {
		UUID best = null;
		int max = 0;
		boolean tie = false;
		for (var e : counts.entrySet()) {
			if (e.getValue() > max) {
				best = e.getKey();
				max = e.getValue();
				tie = false;
			} else if (e.getValue() == max) {
				tie = true;
			}
		}
		return best == null || tie || max <= floor ? null : best;
	}

	private Player alivePlayer(GameState g, UUID actor) {
		var p = g.player(actor).orElseThrow(() -> bad("ACTION_NOT_ALLOWED", "Not a player in this game"));
		if (!p.isAlive()) throw bad("PLAYER_DEAD", "Dead players cannot act");
		return p;
	}

	private static void requirePhase(GameState g, Phase phase) {
		if (g.getPhase() != phase) throw bad("PHASE_MISMATCH", "Not allowed during " + g.getPhase());
	}

	private static String cleanText(String text) {
		var t = text == null ? "" : text.strip();
		if (t.isEmpty() || t.length() > TEXT_MAX) throw ApiException.badRequest("Text must be 1-" + TEXT_MAX + " characters");
		return t;
	}

	private static Map<String, Object> constraints(Object... kv) {
		var m = new LinkedHashMap<String, Object>();
		for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
		return m;
	}

	static ApiException bad(String code, String detail) {
		return new ApiException(HttpStatus.CONFLICT, code, detail);
	}

	// ---------------------------------------------------------------- payload (khớp docs/api/WEBSOCKET.md)

	record NarratorInfo(String mode, UUID playerId) {}
	record SeatView(UUID id, String displayName, int seat) {}
	record GameStarted(UUID gameId, NarratorInfo narrator, List<SeatView> players, Map<Role, Integer> roleCounts) {}
	record RolePickStarted(int cardCount, Instant endsAt) {}
	record CardPicked(int index, UUID playerId, boolean auto) {}
	record RoleAssigned(Role role, List<UUID> teammates) {}
	record PhaseChanged(Phase phase, int day, Instant endsAt, Role step) {}
	record ActionRequired(Role role, List<UUID> candidates, Instant endsAt, Map<String, Object> constraints) {}
	record Potions(boolean heal, boolean poison) {}
	record ActionAck(String actionType, UUID targetId) {}
	record WolfChoice(UUID wolfId, UUID targetId) {}
	record WolfTargets(List<WolfChoice> choices) {}
	record ChatLine(UUID id, UUID fromId, String text) {}

	record Reaction(UUID fromId, String emoji) {}

	record NarratorChanged(UUID playerId, UUID previousId) {}
	record DeathView(UUID playerId) {}
	record NightResult(int day, List<DeathView> deaths) {}
	record PlayerDied(UUID playerId, String cause, UUID by) {}
	record VoteProgress(int votedCount, int aliveCount) {}
	record VoteChoice(UUID voterId, UUID targetId) {}
	record VoteTargets(List<VoteChoice> votes) {}
	record TallyRow(UUID targetId, int votes, List<UUID> voterIds) {}
	record VoteResult(int day, List<TallyRow> tally, int blank, DeathView eliminated) {}
	record RoleView(UUID playerId, Role role, boolean alive) {}
	record GameEnded(String winner, List<RoleView> roles) {}
	record NightChoiceView(UUID playerId, Role role, UUID targetId) {}
	record FullView(List<RoleView> roles, List<NightChoiceView> nightChoices, UUID silencedId, UUID bittenId,
			boolean curseIntent) {}
	record PlayerView(UUID id, String displayName, int seat, boolean alive, Role revealedRole) {}
	record CardView(int index, boolean taken, boolean mine) {}
}

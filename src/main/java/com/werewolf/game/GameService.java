package com.werewolf.game;

import com.werewolf.common.error.ApiException;
import com.werewolf.common.realtime.EventSender;
import com.werewolf.room.GameHooks;
import com.werewolf.room.RoomLocks;
import com.werewolf.room.RoomService;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

/**
 * Nối engine với hạ tầng: lock phòng, lưu Redis, hẹn giờ, gửi STOMP. Mỗi thao tác: lock → load → engine → save →
 * gửi sự kiện → hẹn giờ pha mới (nếu pha đổi). Timer cũ thấy {@code version} lệch thì bỏ qua.
 */
@Service
public class GameService implements GameHooks {

	private static final Logger log = LoggerFactory.getLogger(GameService.class);
	static final int MIN_PLAYERS = 8;

	private final RoomService rooms;
	private final RoomLocks locks;
	private final GameStore store;
	private final EventSender events;
	private final ApplicationEventPublisher publisher;
	private final Random random = new SecureRandom();
	private final GameEngine engine = new GameEngine(Clock.systemUTC(), random);
	// shortcut: timer trong JVM, chỉ 1 instance BE; restart thì khôi phục từ endsAt trong Redis (recoverTimers)
	private final ScheduledExecutorService timers = Executors.newScheduledThreadPool(1, Thread.ofVirtual().factory());
	private final Map<String, ScheduledFuture<?>> pending = new ConcurrentHashMap<>();

	GameService(RoomService rooms, RoomLocks locks, GameStore store, EventSender events, ApplicationEventPublisher publisher) {
		this.publisher = publisher;
		this.rooms = rooms;
		this.locks = locks;
		this.store = store;
		this.events = events;
	}

	/** POST /rooms/{code}/start (§2). */
	void start(String code, UUID userId) {
		locks.run(code, () -> {
			var info = rooms.prepareStart(code, userId);
			var members = info.members();
			var narrator = info.settings().narrator();
			UUID narratorId = switch (narrator.mode()) {
				case AUTO -> null;
				case PLAYER -> narrator.playerId();
				case RANDOM -> {
					var humans = members.stream().filter(m -> !m.bot()).toList(); // bot không làm quản trò
					yield humans.get(random.nextInt(humans.size())).id();
				}
			};
			var seats = members.stream().filter(m -> !m.id().equals(narratorId))
					.map(m -> new GameEngine.Seat(m.id(), m.displayName())).toList();
			if (seats.size() < MIN_PLAYERS) {
				throw ApiException.conflict("NOT_ENOUGH_PLAYERS", "Need at least " + MIN_PLAYERS + " players");
			}
			int cards = info.settings().roleCounts().values().stream().mapToInt(Integer::intValue).sum();
			if (cards != seats.size()) {
				throw ApiException.conflict("ROLE_COUNT_MISMATCH", cards + " role cards for " + seats.size() + " players");
			}
			rooms.markInGame(code);
			var out = new Outbox();
			var g = engine.create(code, seats, narratorId, info.hostId(), info.settings(), out);
			members.stream().filter(RoomService.StartMember::bot).forEach(m -> g.getBots().add(m.id()));
			persist(g, out, -1);
		});
	}

	/** SEND /app/rooms/{code}/actions. */
	void act(String code, UUID userId, GameAction action) {
		locks.run(code, () -> withEvictOnError(code, () -> {
			var g = store.find(code).orElseThrow(() -> GameEngine.bad("PHASE_MISMATCH", "No game is running"));
			// Chơi lại ngay: chủ phòng hoặc quản trò đưa cả phòng về LOBBY mà không chờ hết 15 giây.
			if (g.getPhase() == Phase.ENDED && "ADVANCE_PHASE".equals(action.type())
					&& (userId.equals(g.getNarratorId()) || userId.equals(g.getHostId()))) {
				close(code);
				return;
			}
			var version = g.getVersion();
			var out = new Outbox();
			engine.handle(g, userId, action, out);
			persist(g, out, version);
		}));
	}

	private void withEvictOnError(String code, Runnable action) {
		try {
			action.run();
		} catch (RuntimeException e) {
			store.evict(code);
			throw e;
		}
	}

	private void onTimer(String code, long version) {
		try {
			locks.run(code, () -> withEvictOnError(code, () -> store.find(code).filter(g -> g.getVersion() == version).ifPresent(g -> {
				if (g.getPhase() == Phase.ENDED) {
					close(code);
					return;
				}
				var out = new Outbox();
				engine.advance(g, out);
				persist(g, out, version);
			})));
		} catch (RuntimeException e) {
			log.error("Game timer failed for room {}", code, e);
		}
	}

	private void persist(GameState g, Outbox out, long oldVersion) {
		store.save(g);
		var spectators = rooms.spectatorIds(g.getRoomCode());
		dispatch(g, out, spectators);
		sendViews(g, spectators);
		publisher.publishEvent(new Voice.Changed(g.getRoomCode(), voices(g, spectators)));
		if (g.getVersion() != oldVersion) {
			schedule(g);
			scheduleBots(g);
		}
	}

	/** Mỗi pha mới: mỗi bot nghĩ 1,5–4,5 giây rồi hành động (nếu vai/pha cho phép), như người thật. */
	private void scheduleBots(GameState g) {
		var code = g.getRoomCode();
		var version = g.getVersion();
		for (var bot : g.getBots()) {
			timers.schedule(() -> botAct(code, version, bot), 1500 + random.nextInt(3000), TimeUnit.MILLISECONDS);
		}
	}

	private void botAct(String code, long version, UUID bot) {
		try {
			locks.run(code, () -> withEvictOnError(code, () -> store.find(code).filter(g -> g.getVersion() == version).ifPresent(g -> {
				var action = BotBrain.decide(g, bot, random);
				if (action == null) return;
				var out = new Outbox();
				engine.handle(g, bot, action, out);
				persist(g, out, version);
			})));
		} catch (RuntimeException e) {
			log.warn("Bot {} could not act in room {}: {}", bot, code, e.getMessage());
		}
	}

	private void schedule(GameState g) {
		var delay = Math.max(0, Duration.between(Instant.now(), g.getEndsAt()).toMillis());
		var code = g.getRoomCode();
		var version = g.getVersion();
		var previous = pending.put(code, timers.schedule(() -> onTimer(code, version), delay, TimeUnit.MILLISECONDS));
		if (previous != null) previous.cancel(false);
	}

	private void close(String code) {
		cancelTimer(code);
		publisher.publishEvent(new Voice.Changed(code, Map.of()));
		store.delete(code);
		rooms.returnToLobby(code);
	}

	/** Gửi theo đúng thứ tự engine ghi; seq công khai giữ chỗ một lần cho cả lô. */
	private void dispatch(GameState g, Outbox out, List<UUID> spectators) {
		var code = g.getRoomCode();
		var publicCount = (int) out.items.stream().filter(o -> o.to() == Outbox.To.PUBLIC).count();
		var seq = publicCount == 0 ? 0 : rooms.reserveSeqs(code, publicCount);
		var viewers = viewers(g, spectators);
		for (var o : out.items) {
			switch (o.to()) {
				case PUBLIC -> events.toRoom(code, seq++, o.type(), o.payload());
				case USERS -> o.users().forEach(u -> events.toUser(u, code, o.type(), o.payload()));
				case VIEWERS -> viewers.forEach(u -> events.toUser(u, code, o.type(), o.payload()));
				case GHOSTS -> {
					var to = new LinkedHashSet<>(viewers);
					to.addAll(engine.deadPlayers(g));
					to.forEach(u -> events.toUser(u, code, o.type(), o.payload()));
				}
			}
		}
	}

	/** Quản trò là người + khán giả: luôn thấy toàn bộ vai (§1.1, §4.2). */
	private List<UUID> viewers(GameState g, List<UUID> spectators) {
		var ids = new ArrayList<>(spectators);
		if (g.getNarratorId() != null) ids.add(g.getNarratorId());
		return ids;
	}

	private void sendViews(GameState g, List<UUID> spectators) {
		var code = g.getRoomCode();
		if (g.getNarratorId() != null) events.toUser(g.getNarratorId(), code, "NARRATOR_VIEW", engine.fullView(g, false));
		var spectatorView = engine.fullView(g, true);
		spectators.forEach(u -> events.toUser(u, code, "SPECTATOR_VIEW", spectatorView));
	}

	private void cancelTimer(String code) {
		var f = pending.remove(code);
		if (f != null) f.cancel(false);
	}

	@EventListener(ApplicationReadyEvent.class)
	void recoverTimers() {
		for (var code : store.allCodes()) store.find(code).ifPresent(this::schedule);
	}

	/** Quyền mic/nghe của mọi người trong ván (GAME_RULES §5); rỗng nếu không có ván. */
	public Map<UUID, Voice> voices(String code) {
		return store.find(code).map(g -> voices(g, rooms.spectatorIds(code))).orElse(Map.of());
	}

	Map<UUID, Voice> voices(GameState g, List<UUID> spectators) {
		var phase = g.getPhase();
		var night = phase == Phase.NIGHT || phase == Phase.NIGHT_WITCH;
		var ended = phase == Phase.ENDED;
		var all = new java.util.HashMap<UUID, Voice>();
		for (var p : g.getPlayers()) {
			if (p.isLeft()) {
				all.put(p.getId(), new Voice(null, null)); // rời giữa ván: bị gỡ khỏi cả hai kênh
			} else if (p.isAlive()) {
				var talk = !phase.isDay() || !p.getId().equals(g.getSilencedToday());
				var main = night ? new Voice.Grant(false, false) : new Voice.Grant(talk, true);
				var wolf = p.getRole() != null && p.getRole().wolfSide && !ended
						? (night ? new Voice.Grant(true, true) : new Voice.Grant(false, false)) : null;
				all.put(p.getId(), new Voice(main, wolf));
			} else {
				all.put(p.getId(), new Voice(ghost(phase), null));
			}
		}
		spectators.forEach(u -> all.put(u, new Voice(ghost(phase), null)));
		// Quản trò là người: nghe và nói ở cả hai kênh mọi pha (không phải người chơi trong g.players)
		if (g.getNarratorId() != null) all.put(g.getNarratorId(), new Voice(new Voice.Grant(true, true), new Voice.Grant(true, true)));
		return all;
	}

	/** Người chết / khán giả: không bao giờ phát; nghe ban ngày, hết ván nói + nghe tất cả. */
	private static Voice.Grant ghost(Phase phase) {
		if (phase == Phase.ENDED) return new Voice.Grant(true, true);
		return new Voice.Grant(false, !(phase == Phase.NIGHT || phase == Phase.NIGHT_WITCH));
	}

	// ---------------------------------------------------------------- GameHooks (đang giữ lock phòng)

	@Override
	public Object snapshot(String code, UUID userId, boolean spectator) {
		return store.find(code).map(g -> engine.snapshot(g, userId, spectator)).orElse(null);
	}

	@Override
	public void afterSync(String code, UUID userId, boolean spectator) {
		store.find(code).ifPresent(g -> {
			if (spectator || userId.equals(g.getNarratorId())) {
				events.toUser(userId, code, spectator ? "SPECTATOR_VIEW" : "NARRATOR_VIEW", engine.fullView(g, spectator));
			} else if (g.getPhase() == Phase.NIGHT && g.getNightStep() == Role.WEREWOLF && g.aliveWolves().contains(userId)) {
				events.toUser(userId, code, "WOLF_TARGETS", engine.wolfTargets(g)); // F5 giữa đêm vẫn thấy bầy chọn ai
			}
		});
	}

	@Override
	public void chat(String code, UUID userId, String text, String channel, boolean spectator) {
		var g = store.find(code).orElseThrow(() -> GameEngine.bad("PHASE_MISMATCH", "No game is running"));
		var out = new Outbox();
		engine.chat(g, userId, text, channel, spectator, out);
		dispatch(g, out, rooms.spectatorIds(code));
	}

	@Override
	public void react(String code, UUID userId, String emoji, boolean spectator) {
		var g = store.find(code).orElseThrow(() -> GameEngine.bad("PHASE_MISMATCH", "No game is running"));
		var out = new Outbox();
		engine.react(g, userId, emoji, spectator, out);
		dispatch(g, out, rooms.spectatorIds(code));
	}

	/** POST /rooms/{code}/narrator: chủ phòng đổi quản trò giữa ván ({@code newId} null = hệ thống). */
	void changeNarrator(String code, UUID hostId, UUID newId) {
		locks.run(code, () -> withEvictOnError(code, () -> {
			var g = store.find(code).orElseThrow(() -> ApiException.conflict("PHASE_MISMATCH", "No game is running"));
			var old = g.getNarratorId();
			if (java.util.Objects.equals(old, newId)) return;
			rooms.swapNarrator(code, hostId, old, newId);
			var out = new Outbox();
			engine.changeNarrator(g, newId, out);
			persist(g, out, g.getVersion());
		}));
	}

	@Override
	public void onLeave(String code, UUID userId, UUID newHostId) {
		withEvictOnError(code, () -> store.find(code).ifPresent(g -> {
			var version = g.getVersion();
			var out = new Outbox();
			engine.onLeave(g, userId, newHostId, out);
			persist(g, out, version);
		}));
	}

	@Override
	public void onRoomClosed(String code) {
		cancelTimer(code);
		publisher.publishEvent(new Voice.Changed(code, Map.of()));
		store.delete(code);
	}
}

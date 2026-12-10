# WebSocket (STOMP) contract — v1

Đã hiện thực ở BE (sprint 3): toàn bộ sự kiện và hành động trong tài liệu này và quyền mic trên LiveKit (`rtc`, xem REST.md mục RTC).

## Kết nối

- Endpoint: `wss://<be-host>/ws` (WebSocket thuần, không SockJS). Client gợi ý: `@stomp/stompjs`.
- Frame `CONNECT` phải có header `Authorization: Bearer <accessToken>`. Sai/thiếu → server trả `ERROR` và đóng.
- Heartbeat: `10000,10000`.
- Token hết hạn giữa chừng: kết nối hiện tại vẫn sống; khi nối lại thì dùng token mới.

## Đích (destinations)

| Hướng | Destination | Ý nghĩa |
|---|---|---|
| Subscribe | `/topic/rooms/{code}` | Sự kiện công khai của phòng. Chỉ thành viên mới subscribe được; người ngoài → frame `ERROR` và đóng kết nối. Nên gọi REST `join` trước rồi mới subscribe. |
| Subscribe | `/user/queue/events` | Sự kiện riêng cho user này (vai trò, kết quả soi, chat sói...). |
| Subscribe | `/user/queue/errors` | Lỗi khi xử lý action do user gửi. |
| Send | `/app/rooms/{code}/actions` | Mọi hành động trong ván. |
| Send | `/app/rooms/{code}/chat` | Chat chữ `{ text, channel?: "ROOM" \| "SPECTATOR" }` (≤ 200 ký tự, mặc định `ROOM`). Quyền chat: GAME_RULES §4.1. ✅ kênh `ROOM` ở LOBBY |
| Send | `/app/rooms/{code}/react` | Thả emoji lên avatar của mình `{ emoji }`, emoji thuộc `👍 😂 😮 😡 😢 🤔 👏 🐺`. Cùng quyền với chat kênh `ROOM` (GAME_RULES §4.1); ở LOBBY ai cũng được. Bấm dồn dưới 0,7 giây bị bỏ qua (không báo lỗi). |
| Send | `/app/rooms/{code}/sync` | Xin snapshot đầy đủ (sau reconnect / hổng `seq`). |

> Thông tin bí mật **không bao giờ** đi qua `/topic`. Nhóm sói nhận tin của nhau qua `/user/queue/events` của từng con sói (server fan-out).

## Phong bì sự kiện (server → client)

```ts
type Envelope<T> = {
  type: string;       // xem bảng dưới
  roomCode: string;
  seq: number | null; // chỉ sự kiện công khai (/topic) có seq, tăng liên tục theo phòng; sự kiện riêng = null
  ts: string;         // ISO-8601
  payload: T;
};
```

Client giữ `lastSeq` (lấy từ `ROOM_SNAPSHOT.publicSeq`). Nhận sự kiện công khai có `seq > lastSeq + 1` → gọi `sync`. Sự kiện riêng bị lỡ cũng được bù lại vì snapshot chứa toàn bộ thông tin riêng của user (`me`).

## Hành động (client → server)

Gửi tới `/app/rooms/{code}/actions`:

```ts
type Action =
  | { type: "NIGHT_TARGET"; targetId: string | null }   // Sói/Tiên tri/Bảo vệ/Pháp sư câm lặng chọn mục tiêu; null = bỏ. Chỉ trong bước của vai mình (PHASE_CHANGED.step), sai lượt → ACTION_NOT_ALLOWED
  | { type: "PICK_CARD"; index: number }               // Trong ROLE_PICK: lấy thẻ úp số index (0-based)
  | { type: "CURSE"; enabled: boolean }               // Sói nguyền: nguyền mục tiêu bầy vừa chốt thay vì giết. Chỉ trong bước của Sói nguyền (step = CURSED_WOLF), sai lượt → ACTION_NOT_ALLOWED
  | { type: "WITCH_ACTION"; heal: boolean; poisonTargetId: string | null }  // Phù thủy, trong NIGHT_WITCH
  | { type: "HUNTER_SHOT"; targetId: string | null }    // Thợ săn, trong HUNTER_SHOT
  | { type: "VOTE"; targetId: string | null }           // Bỏ phiếu ban ngày; null = bỏ phiếu trắng
  | { type: "WOLF_CHAT"; text: string }                 // Chat text giữa sói ban đêm, ≤ 200 ký tự
  | { type: "SKIP_DISCUSSION" }                         // Host (khi quản trò AUTO) hoặc quản trò: kết thúc thảo luận sớm
  | { type: "ADVANCE_PHASE" };                          // Quản trò là người: kết thúc sớm pha đang chạy. Trong ENDED: chủ phòng hoặc quản trò đưa cả phòng về LOBBY ngay (chơi lại)
```

Có thể đổi lựa chọn nhiều lần trước khi hết giờ; lựa chọn cuối cùng có hiệu lực. Server kiểm tra pha, vai, người còn sống, mục tiêu hợp lệ; sai thì gửi lỗi về `/user/queue/errors`:

```json
{ "code": "ACTION_NOT_ALLOWED", "message": "Not your turn", "actionType": "VOTE" }
```

Mã lỗi: `ACTION_NOT_ALLOWED`, `INVALID_TARGET`, `PHASE_MISMATCH`, `PLAYER_DEAD`, `PLAYER_SILENCED`, `CHAT_NOT_ALLOWED`, `NOT_HOST`, `NOT_NARRATOR`, `CARD_TAKEN`, `ALREADY_PICKED`.

## Sự kiện công khai — `/topic/rooms/{code}`

| type | payload | Khi nào |
|---|---|---|
| `PLAYER_JOINED` | `{ player: Member }` | Có người vào phòng (kể cả vào lại làm khán giả) |
| `PLAYER_LEFT` | `{ playerId, newHostId: string \| null, kicked: boolean }` | Rời/bị kick, hoặc mất kết nối quá 60 giây khi đang chơi (GAME_RULES §4). `newHostId`: người kế tiếp trong danh sách khi chủ phòng rời. `kicked`: chủ phòng mời ra (FE của người đó rời trang và báo lý do) |
| `ROOM_LOCKED` | `{ locked }` | Chủ phòng khoá/mở phòng |
| `REACTION` | `{ fromId, emoji }` | Có người thả emoji (FE hiện trên avatar vài giây) |
| `NARRATOR_CHANGED` | `{ playerId: string \| null, previousId: string \| null }` | Chủ phòng đổi quản trò giữa ván. `playerId` null = hệ thống. Người mới thôi là khán giả (`isSpectator = false`), quản trò cũ (nếu là người) thành khán giả |
| `PLAYER_CONNECTION` | `{ playerId, connected }` | Mất/có lại kết nối WS |
| `SETTINGS_UPDATED` | `{ settings: RoomSettings }` | Host đổi cài đặt, hoặc quản trò được chọn rời phòng (về `AUTO`) |
| `GAME_STARTED` | `{ gameId, narrator: { mode: "AUTO" \| "PLAYER", playerId: string \| null }, players: [{id, displayName, seat}], roleCounts: {WEREWOLF: 2, SEER: 1, BODYGUARD: 1, WITCH: 1, VILLAGER: 3} }` | Bắt đầu ván. `RANDOM` đã được bốc thành `PLAYER`. `players` không gồm quản trò |
| `PHASE_CHANGED` | `{ phase, day, endsAt, step: Role \| null }` | Mỗi lần đổi pha (xem GAME_RULES.md). Ban đêm phát lại mỗi bước (GAME_RULES §3.0): `phase` = `NIGHT` (bước Phù thủy: `NIGHT_WITCH`), `step` = vai đang được gọi theo thứ tự `WEREWOLF` (cả bầy Sói, kể cả Sói nguyền), `MINION` (chỉ đêm 1), `CURSED_WOLF`, `SEER`, `WITCH`, `HUNTER`, `BODYGUARD`, `SILENCER`; chỉ có bước của vai nằm trong `roleCounts` (bước `WEREWOLF` luôn có). Vai đã chết vẫn được gọi, hết giờ không hành động = không chọn gì; ngoài đêm `step` = null |
| `NIGHT_RESULT` | `{ day, deaths: [{playerId}] }` | Sáng ra; `deaths` rỗng nếu không ai chết. Không có vai: vai người chết giữ kín tới `GAME_ENDED`. **Không còn `silencedId`**: người chơi khác không được biết ai bị câm (GAME_RULES §1). Người bị câm biết qua lời dẫn riêng `SILENCED` và `ROOM_SNAPSHOT.me.silenced`; quản trò là người/khán giả qua `NARRATOR_VIEW`/`SPECTATOR_VIEW.silencedId` |
| `VOTE_PROGRESS` | `{ votedCount, aliveCount }` (`aliveCount` = số người còn sống, kể cả người bị câm, để không lộ ai bị câm) | Mỗi khi có người bỏ phiếu (luôn đi ngay trước `VOTE_TARGETS`) |
| `VOTE_TARGETS` | `{ votes: [{voterId, targetId: string \| null}] }` | Mỗi khi có người bỏ/đổi phiếu trong `DAY_VOTE`: toàn bộ phiếu hiện tại (theo thứ tự ghế; `targetId: null` = phiếu trắng; người chưa bầu không có trong danh sách). Công khai cho cả phòng (GAME_RULES §3.2) |
| `VOTE_RESULT` | `{ day, tally: [{targetId, votes, voterIds}], blank: number, eliminated: {playerId} | null }` | Hết giờ bỏ phiếu. Phiếu công khai sau khi chốt. Không có vai người bị treo |
| `CHAT_MESSAGE` | `{ id, fromId, text }` | Tin chat chung (không lưu lịch sử). ✅ |
| `NARRATOR_MESSAGE` | `{ id, text, key, params }` | Lời dẫn bằng chữ của hệ thống, ở mọi chế độ quản trò. `key` + `params` để FE tự dịch/định dạng (vd. `key: "NIGHT_FALLS"`, `params: {day: 2}`); `text` là bản tiếng Việt sẵn dùng. FE hiện kiểu gõ từng ký tự trong dòng dưới danh sách thẻ; tin mới đến khi tin cũ chưa gõ xong thì hiện hết tin cũ ngay rồi gõ tin mới. Mỗi đêm quản trò gọi từng vai bằng `key: "NIGHT_WAKE"` / `"NIGHT_SLEEP"` (`params: {role}`, công khai, GAME_RULES §3.0). Mỗi bước ban đêm chạy hết `endsAt` dù người được gọi đã chọn xong (không kết thúc sớm, để không lộ ai đã chọn); FE không nên đoán pha đổi ngay sau `ACTION_ACK`. Lời dẫn `VOTE_NONE` là "Hoà phiếu, không ai bị treo cổ hôm nay." khi đồng số phiếu cao nhất, ngược lại "Không ai bị treo cổ hôm nay." Ngoài ra có lời dẫn **riêng** cùng kiểu `NARRATOR_MESSAGE` gửi qua `/user/queue/events` (seq = null) cho người được gọi (`key` = `<ROLE>_PROMPT`, vd. `SEER_PROMPT`) và người bị câm (`key: "SILENCED"`); quản trò là người và khán giả nhận bản sao. FE gom cả tin công khai lẫn riêng vào khung chat quản trò |
| `ROLE_PICK_STARTED` | `{ cardCount, endsAt }` | Chế độ `PICK`: hiện hàng thẻ úp |
| `CARD_PICKED` | `{ index, playerId, auto: boolean }` | Chế độ `PICK`: thẻ `index` đã có người lấy (không lộ vai). `auto = true` khi hệ thống chia lúc hết giờ. Người lấy nhận `ROLE_ASSIGNED` riêng. Thứ tự sự kiện theo `seq` là thứ tự server chấp nhận |
| `PLAYER_DIED` | `{ playerId, cause: "LEFT" \| "SHOT", by: string \| null }` | Chết ngoài đêm/bỏ phiếu: rời phòng giữa ván (kể cả mất kết nối quá 60 giây), hoặc bị Thợ săn bắn (`by` = Thợ săn). Không có vai |
| `RETURNED_TO_LOBBY` | `{ room: RoomDetail }` | Hết pha `ENDED` (15s, hoặc chủ phòng/quản trò bấm `ADVANCE_PHASE` để chơi lại ngay): phòng về LOBBY, khán giả thành thành viên nếu còn chỗ. FE thay state phòng bằng `room` |
| `GAME_ENDED` | `{ winner: "VILLAGERS" | "WEREWOLVES", roles: [{playerId, role, alive}] }` | Kết thúc ván, lộ toàn bộ vai (lần đầu người chơi thấy vai người khác) |

## Sự kiện riêng — `/user/queue/events`

| type | payload | Gửi cho |
|---|---|---|
| `ROLE_ASSIGNED` | `{ role, teammates?: string[] }` | Lúc nhận thẻ: chỉ có `role`. Đầu `ROLE_REVEAL`: gửi lại cho mọi người, phe Sói có `teammates`. Người bị nguyền nhận lại khi đổi vai (GAME_RULES §2.2). Kẻ phản bội: `teammates` = các Sói (chỉ nhận lúc `ROLE_REVEAL`, không cập nhật sau) |
| `NIGHT_ACTION_REQUIRED` | `{ role, candidates: string[], endsAt, constraints? }` | Người có hành động đêm, gửi đúng lúc vai đó được gọi (`endsAt` = hết bước). Sói/Sói nguyền nhận ở bước `WEREWOLF`; Sói nguyền nhận thêm ở bước `CURSED_WOLF` (`constraints.curseAvailable`, `candidates` rỗng; không gửi khi đã dùng lời nguyền). Kẻ phản bội và Thợ săn không nhận. Bảo vệ: `constraints.cannotProtect`. Pháp sư: `constraints.cannotSilence`. Phù thủy (bước `NIGHT_WITCH`): `constraints.bittenId` (mục tiêu của bầy Sói, kể cả khi đã được Bảo vệ; `null` nếu bầy không chọn được ai hoặc Phù thủy đã hết bình cứu), `constraints.potions` |
| `WOLF_TARGETS` | `{ choices: [{wolfId, targetId}] }` | Mọi Sói còn sống, mỗi khi một Sói chọn/đổi mục tiêu (`targetId: null` = Sói đó bỏ lượt; Sói chưa chọn không có trong `choices`). Gửi lại cho Sói ngay sau `ROOM_SNAPSHOT` nếu đang `NIGHT`. Bầy cắn người được chọn nhiều nhất; hoà thì người đạt mức đó sớm hơn (GAME_RULES §3.1) |
| `WOLF_CHAT` | `{ id, fromId, text }` | Các Sói còn sống, quản trò là người, khán giả (ban đêm) |
| `SEER_RESULT` | `{ targetId, isWerewolf }` | Tiên tri, đầu buổi sáng: có phải phe Sói không |
| `NARRATOR_VIEW` | `FullView = { roles: [{playerId, role, alive}], nightChoices: [{playerId, role, targetId}], silencedId, bittenId, curseIntent }` | Chỉ quản trò là người: khi bắt đầu ván và mỗi khi có lựa chọn ban đêm thay đổi |
| `ACTION_ACK` | `{ actionType, targetId }` | Người vừa gửi action hợp lệ |
| `SPECTATOR_CHAT` | `{ id, fromId, text }` | Kênh chat khán giả trong ván: gửi riêng tới người chết, khán giả, quản trò là người |
| `SPECTATOR_VIEW` | `FullView` (như `NARRATOR_VIEW`, nhưng `nightChoices` **không có lựa chọn của Tiên tri**: chỉ quản trò là người biết Tiên tri soi ai) | Chỉ khán giả (không gồm người chết): khi vào xem, đầu ván, và mỗi khi có thay đổi |
| `ROOM_SNAPSHOT` | xem dưới | Trả lời `sync` |

```ts
type RoomSnapshot = {
  room: RoomDetail;                 // như REST
  publicSeq: number;
  game: null | {
    gameId: string;
    phase: Phase; day: number; endsAt: string | null;
    step: Role | null;              // bước đêm đang chạy (như PHASE_CHANGED.step)
    players: { id: string; seat: number; alive: boolean; revealedRole?: Role }[];  // revealedRole chỉ có khi phase = ENDED
    narrator: { mode: "AUTO" | "PLAYER"; playerId: string | null };
    me: { role: Role | null; alive: boolean; isNarrator: boolean; isSpectator: boolean; teammates?: string[]; currentChoice?: string | null; seerHistory?: {targetId: string; isWerewolf: boolean}[]; silenced?: boolean; cards?: {index: number; taken: boolean; mine: boolean}[] };
    votes?: { votedCount: number; aliveCount: number };
    voteTargets?: { voterId: string; targetId: string | null }[];  // chỉ khi DAY_VOTE, giống payload VOTE_TARGETS
  };
};
```

`me.role` là `null` khi người đó là quản trò. Quản trò là người nhận thêm `NARRATOR_VIEW` ngay sau snapshot.

## Kiểu enum

```ts
type Role  = "WEREWOLF" | "CURSED_WOLF" | "SEER" | "BODYGUARD" | "WITCH" | "HUNTER" | "SILENCER" | "MINION" | "VILLAGER";
type Phase = "ROLE_PICK" | "ROLE_REVEAL" | "NIGHT" | "NIGHT_WITCH" | "HUNTER_SHOT" | "DAY_ANNOUNCE" | "DAY_DISCUSSION" | "DAY_VOTE" | "VOTE_RESULT" | "ENDED";
```

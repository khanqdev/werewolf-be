# Test case luật chơi

Áp dụng cho **game engine ở BE**. Mỗi case có ID; test tự động đặt tên theo ID (vd `GR_VOTE_03_abstain_majority_no_elimination`).

Nguồn luật: [`GAME_RULES.md`](../GAME_RULES.md) và [`api/WEBSOCKET.md`](../api/WEBSOCKET.md). Luật đổi thì sửa GAME_RULES trước, rồi file này, rồi test. File này không chép lại luật, chỉ liệt kê tình huống cần kiểm.

Engine phải nhận `RandomGenerator` qua constructor (production dùng `SecureRandom`) để test chia vai tất định. ❔ = còn cần BE xác nhận.

## 1. Bắt đầu, phân vai, quản trò (GR_SETUP, GR_NARR)

| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_SETUP_01 | Bắt đầu với 7 người chơi (hoặc 8 thành viên nhưng 1 là quản trò) | `409 NOT_ENOUGH_PLAYERS`, phòng vẫn ở `LOBBY` |
| GR_SETUP_02 | Người không phải host gửi lệnh bắt đầu | Bị từ chối |
| GR_SETUP_03 | Bắt đầu với `roleCounts` hợp lệ, 8 / 12 / 20 người | Mỗi vai được chia đúng số lượng host đặt; tổng vai = `n`. Ràng buộc số lượng: xem RC_* |
| GR_SETUP_04 | Cùng generator có seed → cùng phân vai; 10.000 lần với random thật | Mỗi ghế có xác suất vào phe Sói trong ±2% kỳ vọng |
| GR_SETUP_05 | Payload `ROLE_ASSIGNED` tới mỗi người | Chỉ có vai của mình; phe Sói thấy đồng bọn (kể cả Sói nguyền, không lộ ai là Sói nguyền nếu luật không cho); không ai khác nhận vai |
| GR_SETUP_06 | Gửi lệnh bắt đầu 2 lần (double-click) | Chỉ 1 ván được tạo |
| GR_SETUP_07 | Host đổi `revealRoleOnDeath` ở `LOBBY` / khi ván đang chạy | Hợp lệ / bị từ chối |
| GR_SETUP_08 | `ROLE_REVEAL` hết 10 s | Sang `NIGHT`, `day = 1` |
| GR_SETUP_09 | Vai đặc biệt có số lượng 0 | Không ai nhận vai đó; không có pha/sự kiện của vai đó (vd không `NIGHT_WITCH`, không có bước `step` của vai đó trong `PHASE_CHANGED`, không có `SILENCED`) |

### Quản trò (GR_NARR)

| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_NARR_01 | Chế độ `AUTO` (mặc định) | Mọi thành viên là người chơi; mọi người nhận `NARRATOR_MESSAGE` ở mỗi pha |
| GR_NARR_02 | `PLAYER`: host chỉ định X | X không nhận vai, không bầu, không hành động đêm; X nhận `NARRATOR_VIEW` (toàn bộ vai, lựa chọn đêm, `silencedId`, `bittenId`, `curseIntent`) |
| GR_NARR_03 | `RANDOM` | `GAME_STARTED.narrator` đã thành `PLAYER` với đúng 1 thành viên; phân phối đều khi chạy nhiều lần |
| GR_NARR_04 | Quản trò gửi `ADVANCE_PHASE` / người chơi gửi | Pha kết thúc sớm / `NOT_NARRATOR` |
| GR_NARR_05 | `SKIP_DISCUSSION`: chế độ `AUTO` chỉ host, chế độ có người chỉ quản trò | Đúng theo chế độ, còn lại bị từ chối; host đang bị câm cũng bị từ chối (GR_ROLE_SIL_24) |
| GR_NARR_06 | Quản trò là người rời phòng giữa ván | Ván tiếp tục với quản trò `AUTO` |
| GR_NARR_07 | Người chơi thường khi có quản trò là người | Không bao giờ nhận `NARRATOR_VIEW` |

### Chế độ chia vai (GR_DEAL) — GAME_RULES §2.1, WEBSOCKET.md

| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_DEAL_01 | Host đổi `roleDealing` ở `LOBBY` / khi ván đang chạy / người không phải host đổi | Hợp lệ / bị từ chối / `NOT_HOST` |
| GR_DEAL_01b | Phòng mới tạo | `roleDealing = PICK` |
| GR_DEAL_02 | `AUTO` | Không có `ROLE_PICK`; vào thẳng `ROLE_REVEAL`; như GR_SETUP_03–05 |
| GR_DEAL_03 | `PICK`: bắt đầu ván | Pha `ROLE_PICK` 30 s; `ROLE_PICK_STARTED { cardCount = n, endsAt }`; bộ thẻ đúng `roleCounts` |
| GR_DEAL_04 | Payload trong `ROLE_PICK` (`ROLE_PICK_STARTED`, `CARD_PICKED`, `ROOM_SNAPSHOT.me.cards`) | Không chứa vai của thẻ nào ngoài thẻ của chính mình; bộ thẻ xáo ở server mỗi ván (vị trí `index` không đoán được vai qua nhiều ván) |
| GR_DEAL_05 | `PICK_CARD { index }` hợp lệ | Người lấy nhận `ROLE_ASSIGNED` riêng; mọi người nhận `CARD_PICKED { index, playerId, auto: false }` không có vai |
| GR_DEAL_06 | Người đã lấy thẻ gửi `PICK_CARD` lần 2 | Lỗi `ALREADY_PICKED`, giữ thẻ cũ |
| GR_DEAL_07 | 2 người gửi cùng `index` đồng thời (race) | Đúng 1 người được (ai tới server trước); người kia nhận `CARD_TAKEN`; thứ tự `CARD_PICKED` theo `seq` = thứ tự server chấp nhận; không thẻ nào cấp 2 lần |
| GR_DEAL_08 | 20 người bấm ngẫu nhiên cùng lúc (race lớn) | Cuối pha: 20 thẻ, 20 người, ánh xạ 1-1, không ai có 2 vai |
| GR_DEAL_09 | `index` < 0, ≥ `cardCount`, không phải số | `INVALID_TARGET` |
| GR_DEAL_10 | `PICK_CARD` ngoài `ROLE_PICK` / ở chế độ `AUTO` | `PHASE_MISMATCH` |
| GR_DEAL_11 | Mọi người đã lấy thẻ trước 30 s | `ROLE_PICK` kết thúc sớm → `ROLE_REVEAL` |
| GR_DEAL_12 | Hết 30 s còn người chưa lấy (kể cả người mất kết nối) | Hệ thống chia ngẫu nhiên thẻ còn lại; `CARD_PICKED { auto: true }`; người đó nhận `ROLE_ASSIGNED` |
| GR_DEAL_13 | Mất kết nối rồi vào lại trong `ROLE_PICK` | `ROOM_SNAPSHOT.me.cards` đúng (`taken`, `mine`); đã lấy thì `me.role` đúng; chưa lấy thì lấy tiếp được |
| GR_DEAL_14 | Quản trò là người / khán giả gửi `PICK_CARD` | Bị từ chối (`ACTION_NOT_ALLOWED`) |
| GR_DEAL_15 | Sói lấy thẻ (khi các Sói khác chưa lấy) | `ROLE_ASSIGNED` lúc lấy thẻ **chỉ có `role`**, không có `teammates`. Đầu `ROLE_REVEAL`, phe Sói nhận `ROLE_ASSIGNED` thứ 2 với `teammates` đầy đủ |
| GR_DEAL_15b | Chế độ `AUTO` | Cùng hành vi: `teammates` gửi ở đầu `ROLE_REVEAL` |
| GR_DEAL_16 | Người chơi chưa lấy thẻ rời phòng giữa `ROLE_PICK` | Thẻ vẫn trong bộ; hết giờ được chia tự động cho người đó (`auto: true`); đầu `ROLE_REVEAL` người đó thành `LEFT` (chết), lộ vai theo `revealRoleOnDeath`; số thẻ không đổi |
| GR_DEAL_16b | Người đã lấy thẻ rồi rời phòng giữa `ROLE_PICK` | Giữ thẻ; thành `LEFT` ở đầu `ROLE_REVEAL` |
| GR_DEAL_16c | Người rời là Sói / làm phe Sói ≥ còn lại ngay từ đầu | Không crash; kiểm thắng ở cuối pha đầu tiên theo §3.3 |
| GR_DEAL_17 | Cả 2 chế độ, 10.000 ván với bot chọn ngẫu nhiên | Phân phối vai theo ghế đều như GR_SETUP_04 |

## 2. Hành động vai trò (GR_ROLE)

### Sói
| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_ROLE_WW_01 | Phe Sói thống nhất chọn A | A chết ở `NIGHT_RESULT` (nếu không ai cứu) |
| GR_ROLE_WW_02 | 2 Sói chọn 2 người khác nhau (hoà) | Không ai bị cắn |
| GR_ROLE_WW_03 | Không Sói nào chọn trước hết giờ | Không ai bị cắn |
| GR_ROLE_WW_04 | 3 Sói: 2 chọn A, 1 chọn B | A bị cắn (đa số) |
| GR_ROLE_WW_05 | Sói chọn đồng đội phe Sói | Bị từ chối |
| GR_ROLE_WW_06 | Sói chọn người đã chết / `LEFT` | Bị từ chối |
| GR_ROLE_WW_07 | Đổi lựa chọn trước khi hết giờ | Lựa chọn cuối được tính |
| GR_ROLE_WW_08 | Sói gửi hành động ban ngày | Bị từ chối |
| GR_ROLE_WW_09 | Sói đã chết gửi lựa chọn | Bị từ chối, không ảnh hưởng đa số |

### Sói nguyền
| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_ROLE_CW_01 | Sói nguyền chọn mục tiêu cùng bầy (bước `WEREWOLF`) | Phiếu Sói nguyền được tính như Sói thường |
| GR_ROLE_CW_02 | Bầy chốt A, tới bước `CURSED_WOLF` Sói nguyền gửi `CURSE` *nguyền*, không ai cứu A | A không chết; `NIGHT_RESULT` báo không ai chết; `curseUsed = true` |
| GR_ROLE_CW_03 | Người bị nguyền (A) | Nhận lại `ROLE_ASSIGNED` với vai `WEREWOLF` và đồng bọn; các Sói khác biết A; người khác không nhận gì |
| GR_ROLE_CW_04 | Đêm ngay sau khi bị nguyền | A thức cùng bầy Sói, chọn mục tiêu, vào kênh voice Sói (`room-{code}-wolves`) |
| GR_ROLE_CW_05 | A trước đó là Tiên tri / Bảo vệ / Phù thủy / Pháp sư câm lặng | Mất khả năng cũ từ đêm sau (không còn hành động vai cũ) |
| GR_ROLE_CW_06 | A là Thợ săn bị nguyền, sau đó chết | Không được bắn |
| GR_ROLE_CW_07 | Nguyền A nhưng Bảo vệ bảo vệ A | A không đổi phe, không chết; `curseUsed` vẫn `false` |
| GR_ROLE_CW_08 | Nguyền A nhưng Phù thủy dùng bình cứu cho A | Như CW_07 |
| GR_ROLE_CW_09 | Đã nguyền thành công, một đêm sau cố nguyền lần 2 | Bị từ chối |
| GR_ROLE_CW_10 | Hoà phiếu bầy Sói, Sói nguyền chọn nguyền | Không ai bị nguyền, `curseUsed` vẫn `false` |
| GR_ROLE_CW_11 | Sói nguyền đã chết | Không còn quyền nguyền; bầy vẫn giết bình thường |
| GR_ROLE_CW_12 | Người thường (không phải Sói nguyền) gửi lệnh nguyền | Bị từ chối |
| GR_ROLE_CW_15 | Sói nguyền gửi `CURSE` ngoài bước `CURSED_WOLF` (vd trong bước `WEREWOLF`) | `ACTION_NOT_ALLOWED` |
| GR_ROLE_CW_16 | Sói nguyền đã chết hoặc đã nguyền xong | Bước `CURSED_WOLF` vẫn được gọi (`NIGHT_WAKE`/`NIGHT_SLEEP`) và chạy hết giờ; không có `NIGHT_ACTION_REQUIRED` mới |
| GR_ROLE_CW_17 | Sói nguyền gửi `CURSE` trong bước của mình | Bước vẫn chạy hết giờ rồi mới sang bước kế; hết giờ không gửi = không nguyền |
| GR_ROLE_CW_13 | Nguyền khiến phe Sói ≥ người còn lại | Sói thắng ở cuối `DAY_ANNOUNCE` |
| GR_ROLE_CW_14 | `revealRoleOnDeath = true`, người bị nguyền chết sau đó | Lộ vai hiện tại (`WEREWOLF`) ❔ hết ván có hiện vai gốc không |

### Tiên tri
| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_ROLE_SEER_01 | Soi Sói / Sói nguyền | Chỉ Tiên tri nhận `SEER_RESULT { targetId, isWerewolf: true }` |
| GR_ROLE_SEER_02 | Soi từng vai phe Dân (Dân, Bảo vệ, Phù thủy, Thợ săn, Pháp sư) | `isWerewolf: false`; payload không có tên vai |
| GR_ROLE_SEER_03 | Soi lần 2 trong cùng đêm | Bị từ chối (1 người mỗi đêm) |
| GR_ROLE_SEER_04 | Soi chính mình / người chết / quản trò | Bị từ chối |
| GR_ROLE_SEER_05 | Tiên tri bị giết đêm đó | Vẫn nhận `SEER_RESULT` |
| GR_ROLE_SEER_06 | Soi người đã bị nguyền (từ đêm trước) | `isWerewolf: true` |
| GR_ROLE_SEER_07 | Soi A đúng đêm A bị nguyền | `isWerewolf: true` (tính **sau** bước nguyền) |
| GR_ROLE_SEER_08 | Nguyền A thất bại (A được cứu), Tiên tri soi A | `isWerewolf: false` |
| GR_ROLE_SEER_09 | `sync` sau khi vào lại | `ROOM_SNAPSHOT.me.seerHistory` (`{targetId, isWerewolf}`) đủ mọi kết quả cũ, chỉ Tiên tri có |

### Bảo vệ
| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_ROLE_BG_01 | Bảo vệ A, Sói chọn A | A sống; `NIGHT_RESULT` báo không ai chết |
| GR_ROLE_BG_02 | Bảo vệ A 2 đêm liên tiếp | Đêm 2 bị từ chối |
| GR_ROLE_BG_03 | Bảo vệ A, đêm sau B, đêm sau nữa A | Hợp lệ |
| GR_ROLE_BG_04 | Tự bảo vệ, Sói chọn Bảo vệ | Bảo vệ sống |
| GR_ROLE_BG_05 | Tự bảo vệ 2 đêm liên tiếp | Đêm 2 bị từ chối |
| GR_ROLE_BG_06 | Đêm trước bỏ lượt, đêm nay bảo vệ người của 2 đêm trước | Hợp lệ (`bodyguardLastProtected` theo đêm liền trước) |
| GR_ROLE_BG_07 | Bảo vệ B, Sói chọn A | A chết |
| GR_ROLE_BG_08 | Bảo vệ A, Phù thủy độc A | A chết (Bảo vệ không chặn độc) |
| GR_ROLE_BG_09 | Bảo vệ A, Thợ săn bắn A | A chết (bắn không ai cứu được) |

### Phù thủy
| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_ROLE_WITCH_01 | Bước `WITCH` (pha `NIGHT_WITCH`, 20 s), sau Sói, Kẻ phản bội, Sói nguyền, Tiên tri | Chỉ Phù thủy thấy ai bị cắn; không ai bị cắn thì hiển thị "không ai" |
| GR_ROLE_WITCH_02 | Cứu người bị cắn | Người đó sống; hết bình cứu |
| GR_ROLE_WITCH_03 | Dùng bình cứu lần 2 trong ván | Bị từ chối |
| GR_ROLE_WITCH_04 | Cứu khi không ai bị cắn / cứu người không bị cắn | Bị từ chối, không mất bình |
| GR_ROLE_WITCH_05 | Độc A | A chết; hết bình độc |
| GR_ROLE_WITCH_06 | Dùng bình độc lần 2 | Bị từ chối |
| GR_ROLE_WITCH_07 | Dùng cả 2 bình trong cùng đêm (cứu A, độc B) | Hợp lệ: A sống, B chết |
| GR_ROLE_WITCH_08 | Phù thủy bị cắn, tự cứu (còn bình cứu) | Hợp lệ: Phù thủy sống, hết bình cứu |
| GR_ROLE_WITCH_08b | Phù thủy bị cắn, đã dùng bình cứu trước đó | Không tự cứu được, Phù thủy chết |
| GR_ROLE_WITCH_08c | Phù thủy bị cắn, tự cứu **và** độc người khác cùng đêm | Hợp lệ: Phù thủy sống, người bị độc chết |
| GR_ROLE_WITCH_08d | Phù thủy bị cắn, Phù thủy dùng bình cứu, rồi Bảo vệ (gọi sau Phù thủy) bảo vệ đúng Phù thủy | Phù thủy sống; bình cứu **bị tính là đã dùng** |
| GR_ROLE_WITCH_08e | Bảo vệ (gọi sau Phù thủy) bảo vệ người bị cắn A (không phải Phù thủy) | Phù thủy vẫn thấy A là mục tiêu của Sói (không lộ việc Bảo vệ đã cứu); cứu A thì bình cứu vẫn hết |
| GR_ROLE_WITCH_09 | Độc người đã chết / chính mình | Bị từ chối |
| GR_ROLE_WITCH_10 | Sói cắn A, độc B, không cứu | A và B cùng chết; `NIGHT_RESULT` không phân biệt nguyên nhân |
| GR_ROLE_WITCH_11 | Phù thủy đã chết hoặc hết cả 2 bình | `NIGHT_WITCH` **vẫn chạy đủ 20 s** (không lộ thông tin) |
| GR_ROLE_WITCH_12 | Ván không có Phù thủy (bộ vai không có) | Không có pha `NIGHT_WITCH` |
| GR_ROLE_WITCH_13 | Độc Thợ săn | Thợ săn chết và được bắn (`HUNTER_SHOT`) |
| GR_ROLE_WITCH_14 | Hành động Phù thủy gửi trước hoặc sau bước `WITCH` (pha khác `NIGHT_WITCH`) | Bị từ chối |

### Thợ săn
| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_ROLE_HUNTER_01 | Thợ săn bị cắn chết | Sau áp cái chết đêm có pha `HUNTER_SHOT` (15 s); bắn A → `PLAYER_DIED { playerId: A, cause: SHOT, by: Thợ săn }` |
| GR_ROLE_HUNTER_02 | Thợ săn bị treo | `HUNTER_SHOT` chạy sau `VOTE_RESULT` |
| GR_ROLE_HUNTER_03 | Thợ săn trúng độc | Được bắn |
| GR_ROLE_HUNTER_04 | Hết 15 s không chọn / mất kết nối | Không ai chết thêm |
| GR_ROLE_HUNTER_05 | Bắn người được Bảo vệ đêm đó | Vẫn chết (không ai cứu được) |
| GR_ROLE_HUNTER_06 | Bắn người đã chết / chính mình | Bị từ chối |
| GR_ROLE_HUNTER_07 | Người không phải Thợ săn gửi lệnh bắn, hoặc ngoài `HUNTER_SHOT` | Bị từ chối |
| GR_ROLE_HUNTER_08 | Bắn người phe Sói cuối cùng | Dân thắng (kiểm sau `HUNTER_SHOT`) |
| GR_ROLE_HUNTER_09 | Bắn khiến phe Sói ≥ người còn lại | Sói thắng (kiểm sau `HUNTER_SHOT`) |
| GR_ROLE_HUNTER_11 | Thợ săn rời ván (`LEFT`) | Không được bắn ❔ |

### Pháp sư câm lặng (`SILENCER`)

Người bị câm **không làm được gì** từ `DAY_ANNOUNCE` tới hết `VOTE_RESULT` (mic, chat, bầu, khả năng); vẫn nghe, xem, rời phòng được.

| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_ROLE_SIL_01 | Câm A, A sống qua đêm | `NIGHT_RESULT` **không có** `silencedId`; chỉ A nhận lời dẫn riêng `SILENCED` và `ROOM_SNAPSHOT.me.silenced = true`; quản trò là người/khán giả nhận `SILENCED` và `silencedId` trong view; người khác không biết ai bị câm (`VOTE_PROGRESS.aliveCount` vẫn đếm A) |
| GR_ROLE_SIL_02 | Thời gian câm | A không publish được trong `DAY_ANNOUNCE`, `DAY_DISCUSSION`, `DAY_VOTE`, `VOTE_RESULT` (và `HUNTER_SHOT` ban ngày nếu có); đêm kế tiếp và ngày sau đó A nói lại bình thường |
| GR_ROLE_SIL_03 | Mic bị chặn ở server | Token / quyền LiveKit của A có `canPublish = false`; client sửa code để publish vẫn bị SFU từ chối, người khác không nghe được A |
| GR_ROLE_SIL_04 | A vẫn nghe | A vẫn subscribe được kênh chung ban ngày |
| GR_ROLE_SIL_05 | A gửi `VOTE` (kể cả bầu trắng, kể cả từ client đã sửa) | `PLAYER_SILENCED` trên `/user/queue/errors`; không có phiếu của A |
| GR_ROLE_SIL_05c | Mọi người sống **trừ A** đã bầu | `DAY_VOTE` vẫn chạy hết giờ (không kết thúc sớm) |
| GR_ROLE_SIL_05d | `VOTE_PROGRESS` | Tổng số người được bầu không tính A |
| GR_ROLE_SIL_05e | `VOTE_RESULT` | A không có trong danh sách người bầu; đếm phiếu, hoà, phiếu trắng nhiều nhất tính trên những người được bầu |
| GR_ROLE_SIL_05f | UI của A trong `DAY_VOTE` | Nút bầu bị khoá, có ghi chú "Bạn đang bị câm" (FE/E2E) |
| GR_ROLE_SIL_06 | A bị người khác bầu loại | Hợp lệ, A có thể bị loại như bình thường |
| GR_ROLE_SIL_06b | Kiểm điều kiện thắng khi có người bị câm | A vẫn tính là người sống của phe mình (câm không ảnh hưởng thắng thua) |
| GR_ROLE_SIL_06c | Ngày kế tiếp (A không bị câm nữa) | A bầu lại bình thường |
| GR_ROLE_SIL_07 | A gửi chat (kênh `ROOM` hoặc `SPECTATOR`) | `CHAT_NOT_ALLOWED`; A vẫn đọc chat và lời dẫn; FE hiện biểu tượng câm cạnh A |
| GR_ROLE_SIL_08 | Câm chính mình | Bị từ chối |
| GR_ROLE_SIL_09 | Câm A 2 đêm liên tiếp | Đêm 2 bị từ chối |
| GR_ROLE_SIL_10 | Câm A, đêm sau B, đêm sau nữa A | Hợp lệ |
| GR_ROLE_SIL_11 | Đêm trước bỏ lượt, đêm nay câm người của 2 đêm trước | Hợp lệ (chỉ so với mục tiêu của đêm liền trước; bỏ lượt thì được chọn bất kỳ ai) |
| GR_ROLE_SIL_12 | Pháp sư bị giết đúng đêm đã chọn A | A vẫn bị câm ban ngày hôm sau |
| GR_ROLE_SIL_13 | A bị giết đúng đêm bị câm | A chết; không có `SILENCED` cho A (hoặc A được ghi nhưng không có tác dụng — chấp nhận cả hai, miễn A tắt mic như người chết) |
| GR_ROLE_SIL_14 | Câm một Sói | Sói vẫn nói bình thường ở kênh Sói đêm kế tiếp; chỉ bị tắt mic ban ngày |
| GR_ROLE_SIL_15 | Đêm A bị câm, A là Sói | Kênh Sói đêm đó không bị ảnh hưởng (câm chỉ áp dụng ban ngày) |
| GR_ROLE_SIL_16 | Mất kết nối / reload khi đang bị câm | Vào lại: `me.silenced = true`, token LiveKit mới vẫn `canPublish = false` |
| GR_ROLE_SIL_17 | Thợ săn bị câm, bị treo trong ngày đó | Không có `HUNTER_SHOT`, không ai chết thêm |
| GR_ROLE_SIL_18 | Pháp sư bị nguyền | Từ đêm sau mất khả năng câm, thành Sói |
| GR_ROLE_SIL_19 | Câm người chết / quản trò / người `LEFT` | Bị từ chối |
| GR_ROLE_SIL_20 | Pháp sư không chọn trước hết giờ | Không ai bị câm, không có `SILENCED`; bước `SILENCER` luôn chạy hết giờ |
| GR_ROLE_SIL_21 | Quản trò là người khi có người bị câm | Quản trò vẫn nói được; A vẫn câm |
| GR_ROLE_SIL_22 | `roleCounts` không có Pháp sư | Không có bước `SILENCER`, không bao giờ có `SILENCED` |
| GR_ROLE_SIL_24 | Host bị câm gửi `SKIP_DISCUSSION` (quản trò tự động) | `PLAYER_SILENCED`; thảo luận chạy hết giờ |
| GR_ROLE_SIL_25 | Thợ săn từng bị câm, bị giết đêm hôm sau | Được bắn bình thường |
| GR_ROLE_SIL_26 | Người bị câm bấm "Rời phòng" | Được rời, thành `LEFT` |
| GR_ROLE_SIL_23 | Hết `VOTE_RESULT` sang `NIGHT` | Quyền `canPublish` của A được trả theo bảng âm thanh ban đêm (A là dân → vẫn tắt vì là đêm; A là Sói → nói ở kênh Sói) |

### Chung
| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_ROLE_GEN_01 | Dân gửi bất kỳ hành động đêm nào | Bị từ chối |
| GR_ROLE_GEN_02 | Gửi hành động của vai khác (giả mạo payload) | Bị từ chối, ghi log cảnh báo |
| GR_ROLE_GEN_03 | Hành động gửi sau khi pha đã chuyển (`version` cũ) | Bị từ chối |
| GR_ROLE_GEN_04 | Người có vai không hành động trước hết giờ | Bỏ lượt, đêm vẫn kết thúc |
| GR_ROLE_GEN_05 | Mọi người của vai đang được gọi đã chọn | Bước vẫn chạy hết giờ (không kết thúc sớm), rồi mới sang bước kế; event gửi người khác không cho biết ai đã chọn |
| GR_ROLE_GEN_07 | Thứ tự bước đêm 1 khi `roleCounts` có đủ vai | `PHASE_CHANGED.step`: `WEREWOLF`, `MINION`, `CURSED_WOLF`, `SEER`, `WITCH`, `HUNTER`, `BODYGUARD`, `SILENCER`; vai không có trong `roleCounts` bị bỏ qua (riêng `WEREWOLF` luôn có) |
| GR_ROLE_GEN_08 | Đêm 2 trở đi | Không còn bước `MINION`; các bước khác giữ thứ tự |
| GR_ROLE_GEN_09 | Vai đang được gọi đã chết (kể cả Thợ săn, Kẻ phản bội) | Vẫn có `NIGHT_WAKE`/`NIGHT_SLEEP` và bước chạy hết giờ; không ai ngoài người của vai đó nhận `NIGHT_ACTION_REQUIRED` |
| GR_ROLE_GEN_10 | Gửi `NIGHT_TARGET`/`CURSE`/`WITCH_ACTION` khi chưa tới hoặc đã qua bước của vai mình | `ACTION_NOT_ALLOWED` (hoặc `PHASE_MISMATCH` nếu sai pha) |
| GR_ROLE_GEN_11 | Hết giờ bước mà không hành động | Coi như không chọn gì (không cắn/soi/cứu/độc/nguyền/bảo vệ/câm) |
| GR_ROLE_GEN_06 | Thứ tự giải quyết: Sói cắn A, Bảo vệ A, Phù thủy độc A, Tiên tri soi A | A chết (độc); `SEER_RESULT` vẫn gửi |

## 3. Pha ban ngày & bỏ phiếu (GR_DAY, GR_VOTE)

| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_DAY_01 | `DAY_ANNOUNCE` | 8 s, công bố người chết; lộ vai nếu `revealRoleOnDeath` |
| GR_DAY_02 | Người có quyền gửi `SKIP_DISCUSSION` (xem GR_NARR_05) | Sang `DAY_VOTE` ngay |
| GR_DAY_03 | Gửi `SKIP_DISCUSSION` ở pha khác | Bị từ chối |
| GR_VOTE_01 | A nhận nhiều phiếu nhất | A bị loại; vai A lộ nếu `revealRoleOnDeath` |
| GR_VOTE_02 | Hoà phiếu cao nhất | Không ai bị loại; lời dẫn `VOTE_NONE` = "Hoà phiếu, không ai bị treo cổ hôm nay." |
| GR_VOTE_03 | Phiếu trắng nhiều nhất (vd 4 trắng, 3 cho A) | Không ai bị loại |
| GR_VOTE_04 | Phiếu trắng hoà với người nhiều phiếu nhất (3 trắng, 3 cho A) | Không ai bị loại (coi là hoà) |
| GR_VOTE_05 | Không ai bỏ phiếu | Không ai bị loại |
| GR_VOTE_06 | Đổi phiếu trước hết giờ | Phiếu cuối được tính |
| GR_VOTE_07 | Gửi trùng phiếu | Chỉ tính 1 |
| GR_VOTE_08 | Người chết / `LEFT` / khán giả / quản trò / người đang bị câm bỏ phiếu | Bị từ chối |
| GR_VOTE_09 | Bầu cho người chết / người ngoài ván / quản trò | Bị từ chối |
| GR_VOTE_10 | Bầu ngoài `DAY_VOTE` | Bị từ chối |
| GR_VOTE_11 | Mọi người sống (trừ người bị câm) đã bầu | `DAY_VOTE` vẫn chạy hết giờ, ai cũng đổi phiếu được |
| GR_VOTE_12 | 20 người bầu đồng thời (race) | Không mất/không trùng phiếu |
| GR_VOTE_13 | Trong lúc bầu | Chỉ có `VOTE_PROGRESS`, không lộ ai bầu ai; `VOTE_RESULT` công khai |
| GR_VOTE_14 | `revealRoleOnDeath = false`, A bị loại | `VOTE_RESULT` không chứa vai A |
| GR_VOTE_15 | `VOTE_RESULT` | Có `tally` (kèm `voterIds`) và `blank` = số phiếu trắng |

## 4. Điều kiện thắng (GR_WIN) — kiểm vào cuối pha

| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_WIN_01 | Sói cuối cùng bị loại | Dân thắng ở cuối `VOTE_RESULT` |
| GR_WIN_02 | Sói cắn khiến phe Sói = người còn lại | Sói thắng ở cuối `DAY_ANNOUNCE` |
| GR_WIN_03 | Loại nhầm dân khiến phe Sói ≥ người còn lại | Sói thắng ở cuối `VOTE_RESULT` |
| GR_WIN_04 | Phù thủy độc Sói cuối cùng, cùng đêm Sói cắn khiến (nếu không tính độc) Sói ≥ dân | Áp mọi cái chết rồi mới kiểm → hết Sói → Dân thắng |
| GR_WIN_05 | Thắng thua đổi do `HUNTER_SHOT` | Kiểm sau `HUNTER_SHOT`, không chờ pha kế |
| GR_WIN_06 | Sói cuối cùng rời ván giữa `DAY_DISCUSSION` | Không kết thúc ngay; Dân thắng ở **cuối** `DAY_DISCUSSION` |
| GR_WIN_07 | Người phe Dân rời ván khiến phe Sói ≥ còn lại | Sói thắng ở cuối pha đang chạy |
| GR_WIN_08 | Người bị nguyền đổi phe | Tính vào phe Sói khi kiểm |
| GR_WIN_09 | Ván kết thúc (`ENDED`) | Không nhận thêm hành động; lộ toàn bộ vai kể cả khi `revealRoleOnDeath = false`. (Lưu lịch sử ván: sau MVP) |
| GR_WIN_10 | 15 s sau `ENDED`, hoặc quản trò bấm `ADVANCE_PHASE` | `RETURNED_TO_LOBBY { room }`; khán giả thành thành viên nếu còn chỗ |
| GR_WIN_11 | Ván 8, 12, 20 người, đủ mọi vai, bot ngẫu nhiên 1.000 lần | Luôn kết thúc với đúng 1 phe thắng, không kẹt pha |

## 5. Mất kết nối, rời ván, kết nối lại (GR_DC)

| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_DC_01 | Mất mạng 10 s ban ngày rồi vào lại | `sync` → `ROOM_SNAPSHOT` đúng phòng, vai, pha, thời gian còn lại; phiếu đã bỏ vẫn giữ |
| GR_DC_02 | Mất kết nối khi đến lượt hành động đêm (kể cả `NIGHT_WITCH`, `HUNTER_SHOT`) | Vào lại còn giờ thì hành động được; hết giờ thì bỏ lượt |
| GR_DC_03 | Reload trang giữa ván | Như GR_DC_01; không bị coi là rời ván |
| GR_DC_04 | Mất kết nối qua nhiều pha | Vẫn sống, không tự bị loại, chỉ bỏ lượt |
| GR_DC_05 | Bấm "Rời ván" giữa ván | `PLAYER_DIED { cause: LEFT }`, coi như chết; lộ vai theo `revealRoleOnDeath`; kiểm thắng ở cuối pha (GR_WIN_06/07) |
| GR_DC_06 | Người `LEFT` vào lại phòng đang `IN_GAME` | Thành khán giả (xem SP_02) |
| GR_DC_07 | Người chưa từng ở trong ván vào phòng `IN_GAME` | Thành khán giả (xem SP_01), không bị từ chối |
| GR_DC_08 | Host / quản trò là người mất kết nối | Ván vẫn chạy bằng timer |
| GR_DC_09 | Tất cả mất kết nối | Không crash; dọn bởi TTL Redis (GAME_RULES §6) |
| GR_DC_10 | Vào lại từ tab/thiết bị khác cùng tài khoản | Kết nối mới thay thế, kết nối cũ bị đóng |
| GR_DC_11 | Khách xoá dữ liệu trình duyệt rồi vào lại | Là người mới, không chiếm chỗ khách cũ |
| GR_DC_12 | Client thấy hổng `seq` | Tự `sync`, không lặp UI |
| GR_DC_13 | BE restart giữa ván | Ván tiếp tục sau khi client nối lại |
| GR_DC_14 | LiveKit rớt nhưng WebSocket game vẫn sống | Vẫn chơi được; UI báo mất âm thanh và tự nối lại |
| GR_DC_15 | Người bị nguyền đang mất kết nối khi đổi vai | Khi `sync` nhận đúng vai mới `WEREWOLF` và đồng bọn |

## 6. Âm thanh theo pha (GR_AUDIO) — quyền LiveKit do server cấp, chỉ audio

| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_AUDIO_01 | `NIGHT` / `NIGHT_WITCH`, phe Dân sống | Không publish, không subscribe ai |
| GR_AUDIO_02 | `NIGHT`, phe Sói sống (kể cả Sói nguyền) | Publish + chỉ nghe kênh `room-{code}-wolves` |
| GR_AUDIO_03 | Người bị nguyền | Vào kênh Sói từ **đêm sau**, không phải ngay đêm bị nguyền |
| GR_AUDIO_03b | Ban ngày, người bị câm | Không publish, nghe được |
| GR_AUDIO_04 | `NIGHT`, người chết / khán giả | Không publish, không nghe |
| GR_AUDIO_05 | Ban ngày, người chết / khán giả | Không publish, nghe được |
| GR_AUDIO_06 | Quản trò là người | Nói + nghe mọi lúc, cả hai kênh |
| GR_AUDIO_07 | `LOBBY` / `ENDED` | Mọi người nói + nghe |
| GR_AUDIO_08 | Mỗi lần chuyển pha | Quyền cập nhật trước hoặc cùng lúc `PHASE_CHANGED` (không có khoảng hở cho dân nghe Sói) |
| GR_AUDIO_09 | Client cố publish video | Bị từ chối bởi quyền token (MVP chỉ audio) |

## 7. Bảo mật luật chơi (GR_SEC)

| ID | Tình huống | Kỳ vọng |
|---|---|---|
| GR_SEC_01 | Bắt toàn bộ payload WS của 1 dân trong cả ván (kể cả `ROLE_PICK`, xem GR_DEAL_04) | Không chứa vai người khác (trừ khi lộ theo luật), mục tiêu Sói, lời nguyền, `SEER_RESULT`, lựa chọn Bảo vệ, Phù thủy, Pháp sư (trước `NIGHT_RESULT`), phiếu trong lúc bầu |
| GR_SEC_02 | Thời lượng `NIGHT_WITCH` | Luôn 20 s bất kể Phù thủy sống/chết/hết bình |
| GR_SEC_03 | `ROOM_SNAPSHOT` sau `sync` | Cùng mức lọc như event thường; chỉ quản trò là người và khán giả nhận dữ liệu đầy đủ (`NARRATOR_VIEW` / `SPECTATOR_VIEW`) |
| GR_SEC_04 | SUBSCRIBE topic phòng mình không thuộc | Bị từ chối |
| GR_SEC_05 | Gửi hành động với `playerId` của người khác | Server dùng danh tính từ token |
| GR_SEC_06 | Spam 100 hành động/giây | Bị giới hạn, không ảnh hưởng người khác |
| GR_SEC_07 | Tên hiển thị chứa HTML/script | Được escape ở mọi nơi hiển thị (kể cả `NARRATOR_MESSAGE`) |

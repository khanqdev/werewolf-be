# Luật chơi MVP và state machine

## 0. Quyết định đã chốt (chưa ghi ở mục khác)

Các luật còn lại nằm ở §1–§5; mục này chỉ giữ những gì không có chỗ khác.

- **Luồng màn hình**: tạo phòng (tên, mật khẩu) → màn hình phân vai = LOBBY (host chọn số lượng vai, mọi người chờ ở đây) → host bấm **Bắt đầu** → màn hình chơi với lưới thẻ úp (1 cột từ 320px, rồi 2/3/4 cột).
- **Host** được chơi như người thường, trừ khi chính host làm quản trò.
- **Vai người chết giữ kín tới hết ván** (Kam chốt 04/12): chết vì bất cứ lý do gì (bị cắn, bị treo, trúng độc, bị bắn, rời phòng) đều không lộ vai với người chơi. Chỉ khi có phe thắng (`GAME_ENDED`) mới lộ vai của tất cả. Khán giả vẫn thấy mọi vai qua `SPECTATOR_VIEW` (§4.2). Bỏ cài đặt `revealRoleOnDeath`.
- **Mời bạn**: chỉ copy link hoặc mã phòng. Email, lịch sử ván, video: sau MVP.
- Thời gian pha, tên/mật khẩu phòng, ảnh đại diện, đăng nhập mock: xem `docs/api/REST.md`.

## 1. Vai trò

| Vai | Phe | Khả năng |
|---|---|---|
| Sói (`WEREWOLF`) | Sói | Ban đêm cùng chọn 1 người để giết. Biết đồng bọn, nói với nhau ban đêm. |
| Sói nguyền (`CURSED_WOLF`) | Sói | Thức và chọn mục tiêu cùng bầy Sói (bước Sói), rồi có **bước riêng ngay sau** (§3.0) để quyết định nguyền hay không. **Một lần mỗi ván**, thay vì giết, có thể *nguyền* mục tiêu mà bầy vừa chốt: người đó không chết mà âm thầm thành Sói (`WEREWOLF`) từ đêm sau, biết đồng bọn, đổi sang phe Sói. Nếu mục tiêu được Bảo vệ hoặc Phù thủy cứu thì lời nguyền không có tác dụng và **không bị tính là đã dùng**. Tiên tri soi Sói nguyền hoặc người đã bị nguyền → "là Sói". |
| Tiên tri (`SEER`) | Dân | Mỗi đêm soi 1 người: biết người đó **có phải phe Sói hay không** (không biết vai cụ thể). Sói nguyền và người bị nguyền (kể cả trong chính đêm đó) đều ra **là Sói**. |
| Pháp sư câm lặng (`SILENCER`) | Dân | Mỗi đêm chọn 1 người (không phải mình) để **câm**: suốt ban ngày hôm sau (từ `DAY_ANNOUNCE` tới hết `VOTE_RESULT`) người đó **không làm được gì** (Kam chốt 03/12): bị server tắt mic, không chat (mọi kênh), không bỏ phiếu, không dùng khả năng nào trong ngày đó (vd. Thợ săn bị treo trong ngày đó thì không được bắn; host bị câm không bấm được `SKIP_DISCUSSION`). Vẫn nghe, xem và được rời phòng. **Những người chơi khác không biết ai bị câm** (Kam 08/12): chỉ người đó, quản trò là người và khán giả được báo; người sống khác chỉ thấy người đó im lặng. Không câm cùng một người 2 đêm liên tiếp (chỉ so với mục tiêu của **đêm ngay trước**; đêm trước bỏ lượt thì không có giới hạn nào). Không ảnh hưởng kênh Sói ban đêm. Pháp sư chết trong đêm thì lời câm đêm đó vẫn có hiệu lực. |
| Bảo vệ (`BODYGUARD`) | Dân | Mỗi đêm bảo vệ 1 người (có thể là mình) khỏi bị Sói giết. Không bảo vệ cùng một người 2 đêm liên tiếp (chỉ so với đêm ngay trước, giống Pháp sư). Không chặn được bình độc của Phù thủy. |
| Phù thủy (`WITCH`) | Dân | Có **1 bình cứu** và **1 bình độc** cho cả ván. Mỗi đêm, sau khi bầy Sói chốt, được biết ai bị cắn và có thể: dùng bình cứu cho người đó, và/hoặc dùng bình độc giết 1 người bất kỳ. Dùng được cả hai trong cùng một đêm. **Được tự cứu mình.** Phù thủy luôn thấy mục tiêu của bầy Sói, kể cả khi người đó đã được Bảo vệ (không biết việc bảo vệ); dùng bình cứu là **mất bình**, dù người đó vốn đã an toàn. Hết bình vẫn được gọi mỗi đêm như thường (không lộ việc đã dùng); bình đã dùng gửi lại → `ACTION_NOT_ALLOWED`, `NIGHT_ACTION_REQUIRED.constraints.potions` cho FE biết bình nào còn. |
| Kẻ phản bội (`MINION`) | Sói | Không có hành động đêm. Khi vào `ROLE_REVEAL` ("đêm đầu") được biết danh sách Sói; ngoài ra được quản trò gọi **đúng một lần, ở đêm 1** (§3.0) để giữ nhịp; không có hành động, không vào kênh Sói, không biết người bị nguyền về sau. Sói **không** biết ai là Kẻ phản bội. Tiên tri soi ra **không phải Sói**. Khi đếm thắng thua được tính như **Dân** (§3.3), nhưng thắng/thua cùng phe Sói. Sói cắn được Kẻ phản bội. |
| Thợ săn (`HUNTER`) | Dân | Khi chết (bị cắn, bị treo, hoặc trúng độc), được **bắn 1 người** còn sống, người đó chết ngay. Không chọn trong thời gian cho phép = không bắn. Bị nguyền thành Sói thì mất khả năng này. |
| Dân (`VILLAGER`) | Dân | Không có. |

"Số Sói" trong tài liệu này = `WEREWOLF` + `CURSED_WOLF` (kể cả người bị nguyền), **không** gồm Kẻ phản bội. Phe thắng khi Sói thắng = các Sói + Kẻ phản bội.

### 1.1 Quản trò (narrator)

| Chế độ | Ai | Ghi chú |
|---|---|---|
| `AUTO` (mặc định) | Hệ thống | Gửi lời dẫn bằng chữ qua sự kiện `NARRATOR_MESSAGE`. FE hiện từng chữ/ký tự (hiệu ứng gõ) trong một dòng **dưới danh sách thẻ** ở màn hình chính. Voice của hệ thống: sau MVP. |
| `PLAYER` | Một thành viên host chỉ định | Không nhận vai. Thấy toàn bộ vai và lựa chọn ban đêm theo thời gian thực. Nói/nghe được mọi lúc, kể cả kênh Sói ban đêm. Được kết thúc sớm pha đang chạy (`ADVANCE_PHASE`). |
| `RANDOM` | Bốc thăm một thành viên lúc bắt đầu | Như `PLAYER`. |

- Hệ thống **luôn** gửi `NARRATOR_MESSAGE` ở mọi chế độ, để ai cũng theo dõi được diễn biến bằng chữ.
- Quản trò là người mà rời phòng giữa ván (kể cả mất kết nối quá 60 giây, §4) → ván tiếp tục với quản trò `AUTO` của hệ thống.
- **Đổi quản trò giữa ván** (Kam 05/12): chủ phòng chọn hệ thống (`AUTO`) hoặc một **khán giả** làm quản trò (người chơi đã có vai thì không). Quản trò cũ (nếu là người) thành khán giả. Khán giả vốn đã thấy mọi vai nên không lộ thêm gì.
- Chế độ `AUTO`: host giữ quyền `SKIP_DISCUSSION`. Chế độ có người: quyền này thuộc quản trò.

Ngoài phạm vi hiện tại: Cupid, Già làng, Kẻ ngốc... Thêm vai = thêm vào `Role` và các nhánh theo vai trong `GameEngine`.

## 2. Số lượng vai (host chọn)

Host đặt số lượng từng vai trong LOBBY (`settings.roleCounts`, Kam chốt 03/12):

| Vai | Tối thiểu | Tối đa |
|---|---|---|
| Sói (`WEREWOLF`) | 1 | không giới hạn |
| Dân (`VILLAGER`) | 1 | không giới hạn |
| Sói nguyền (`CURSED_WOLF`) | 0 | 1 (tính riêng, không nằm trong số Sói) |
| Tiên tri, Bảo vệ, Phù thủy, Thợ săn, Pháp sư câm lặng, Kẻ phản bội | 0 | 1 mỗi vai |

Ràng buộc kiểm tra mỗi lần host lưu:
- Tổng số thẻ ≤ `maxPlayers`.
- Phe Sói (Sói + Sói nguyền) **ít hơn số người chơi**. Vì luôn có ít nhất 1 Dân nên điều này luôn đúng khi tổng thẻ = số người chơi; không còn luật "ít hơn một nửa" (Kam bỏ 03/12).

Kiểm tra khi bấm bắt đầu: **tổng số thẻ = số người chơi** (không tính quản trò là người và khán giả), nếu không → `409 ROLE_COUNT_MISMATCH`.

Mặc định khi tạo phòng: 2 Sói, 1 Tiên tri, 1 Bảo vệ, 1 Phù thủy, 3 Dân (8 thẻ). Phân thẻ ngẫu nhiên bằng `SecureRandom`.

### 2.1 Cách chia vai (`settings.roleDealing`)

| Chế độ | Diễn ra thế nào |
|---|---|
| `AUTO` | Bắt đầu ván, hệ thống xáo bộ thẻ và chia mỗi người 1 thẻ, rồi vào `ROLE_REVEAL`. |
| `PICK` (mặc định) | Bắt đầu ván vào pha `ROLE_PICK` (45s): mọi người thấy một lưới thẻ úp, số thẻ = số người chơi. Mỗi người bấm chọn 1 thẻ chưa ai lấy (ai bấm trước được trước) và lật để xem vai của mình. Người khác chỉ thấy thẻ đó đã có người lấy, không thấy vai. Hết giờ mà ai chưa chọn thì hệ thống chia ngẫu nhiên thẻ còn lại. Sau đó vào `ROLE_REVEAL`. |

Ở cả hai chế độ, bộ thẻ được xáo phía server; vị trí thẻ úp không tiết lộ gì về vai.

Quy tắc của `PICK` (server quyết định, client chỉ gửi ý định):
- Mỗi người chơi lấy **đúng 1 thẻ**, không đổi được sau khi đã lấy. Quản trò là người không lấy thẻ.
- Hai người bấm cùng một thẻ: xử lý tuần tự trong lock của phòng, **ai tới server trước được**. Người sau nhận lỗi `CARD_TAKEN` và chọn thẻ khác.
- Người đã lấy thẻ mà bấm lại → `ALREADY_PICKED`. `index` ngoài khoảng → `INVALID_TARGET`.
- Tất cả đã lấy thẻ → kết thúc `ROLE_PICK` sớm. Người mất kết nối được chia tự động khi hết giờ.
- Người vào lại sau khi rời (khán giả) không lấy thẻ.
- Rời phòng trong `ROLE_PICK`: người đó vẫn được tính trong bộ thẻ (chưa lấy thì hệ thống chia khi hết giờ), rồi bị coi là `LEFT` (đã chết) ngay khi vào `ROLE_REVEAL`, vai vẫn giấu. Thắng thua xét ở cuối pha như mọi khi.

### 2.2 Khi nào nhận thông tin vai

Ở cả hai chế độ, `ROLE_ASSIGNED` gửi lúc nhận thẻ (chế độ `PICK`: ngay khi lấy thẻ) **chỉ có vai**, không có đồng bọn. Khi vào `ROLE_REVEAL`, mọi người chơi nhận lại `ROLE_ASSIGNED` đầy đủ; phe Sói có thêm `teammates`. Như vậy trong `ROLE_PICK` không ai suy ra được thẻ còn lại.

## 3. State machine

```
LOBBY ─start (host, ≥8 người chơi)─▶ [ROLE_PICK 45s nếu PICK] ─▶ ROLE_REVEAL 10s
  ▲                                                                   │
  │        ┌──────────────────────────────────────────────────────────┘
  │        ▼
  │      NIGHT lần lượt từng vai (§3.0) ─▶ [bước Phù thủy: NIGHT_WITCH 20s]
  │        ▲                                                   │ giải quyết đêm (§3.1)
  │        │                                                   ▼
  │        │      DAY_ANNOUNCE 8s ─▶ [HUNTER_SHOT 15s] ─ thắng? ─▶ ENDED 15s ─▶ LOBBY
  │        │                                                   │ không
  │        │      DAY_DISCUSSION (discussionSeconds) ◀──────────┘
  │        │        ▼
  │        │      DAY_VOTE (voteSeconds; chạy hết giờ, không kết thúc sớm để ai cũng đổi phiếu được)
  │        │        ▼
  │        └──── VOTE_RESULT 8s ─▶ [HUNTER_SHOT 15s] ─ thắng? ─▶ ENDED
```

- `day` bắt đầu từ 1 ở đêm đầu tiên và tăng khi bước sang `NIGHT` mới.
- Mọi chuyển pha do **server** quyết định (timer hoặc điều kiện "mọi người đã hành động"). Client không bao giờ yêu cầu đổi pha, trừ `SKIP_DISCUSSION` (host khi `AUTO`, hoặc quản trò) và `ADVANCE_PHASE` (chỉ quản trò là người).
- Mỗi chuyển pha: tăng `version` trong Redis → phát `PHASE_CHANGED` → `rtc` cập nhật quyền mic (đã có).

### 3.0 Quản trò gọi từng vai ban đêm (Kam 08/12)

Mỗi đêm chạy tuần tự các bước theo thứ tự cố định: **Sói → Kẻ phản bội (chỉ đêm 1) → Sói nguyền → Tiên tri → Phù thủy → Thợ săn → Bảo vệ → Pháp sư câm lặng**. Chỉ vai có trong `roleCounts` khi tạo phòng mới có bước (không có thì bỏ qua; riêng bước Sói luôn có). Mỗi bước là một lần `PHASE_CHANGED` (pha `NIGHT`, riêng bước Phù thủy là `NIGHT_WITCH`) có trường `step` = vai đang được gọi (`WEREWOLF` cho cả bầy Sói kể cả Sói nguyền khi chọn mục tiêu, `MINION`, `CURSED_WOLF`, `SEER`, `WITCH`, `HUNTER`, `BODYGUARD`, `SILENCER`).

- Mỗi bước, quản trò (ở mọi chế độ) đọc lời dẫn công khai `NIGHT_WAKE` ("X thức dậy") rồi, khi bước xong, `NIGHT_SLEEP` ("X nhắm mắt"). Người đang được gọi nhận thêm một lời nhắc riêng (`<ROLE>_PROMPT`) và `NIGHT_ACTION_REQUIRED` (nếu vai đó có hành động). Toàn bộ lời dẫn hiện đầy đủ trong khung chat quản trò.
- **Bước Sói**: mọi Sói còn sống (`WEREWOLF` và `CURSED_WOLF`) chọn mục tiêu cắn như §3.1 bước 1. Hết bước, mục tiêu của bầy được chốt (`bitten`).
- **Bước Kẻ phản bội**: chỉ ở đêm 1, chỉ khi `roleCounts` có `MINION`. Không có hành động (5 giây giữ nhịp). Từ đêm 2 trở đi không gọi nữa.
- **Bước Sói nguyền**: **luôn được gọi** khi `roleCounts` có `CURSED_WOLF`, dù đã nguyền rồi, đã chết hay chưa. Người còn sống và chưa dùng lời nguyền gửi `CURSE` (`enabled` true/false) cho mục tiêu bầy vừa chốt; Đã dùng lời nguyền thì không có hành động, bước chạy hết giờ.
- **Vai đã chết (hoặc đang có người nhưng đã chết hết) vẫn được gọi** và bước chạy hết giờ, để người khác không đoán được ai còn sống. **Mỗi bước luôn chạy hết thời gian của nó, kể cả khi mọi người của vai đó đã chọn xong** (Kam 08/12: kết thúc sớm sẽ lộ ai đã chọn / ai còn sống). Chỉ quản trò là người mới rút ngắn được bằng `ADVANCE_PHASE`. Thợ săn và Kẻ phản bội không có hành động ban đêm nên bước của họ chỉ để giữ nhịp.
- Hành động vẫn đổi được tới hết giờ bước (trừ Phù thủy: quyết định đầu tiên là chốt, gửi lại → `ACTION_NOT_ALLOWED`); lựa chọn cuối có hiệu lực.
- **Hết giờ mà không hành động = không chọn gì** (bỏ lượt): không cắn, không soi, không cứu/độc, không nguyền, không bảo vệ, không câm.
- Thời lượng: Sói `nightSeconds`, Phù thủy 20 giây, Thợ săn và Kẻ phản bội 5 giây, các vai còn lại (Sói nguyền, Tiên tri, Bảo vệ, Pháp sư) 15 giây.
- Chỉ người của vai đang được gọi mới gửi được `NIGHT_TARGET` (bước Sói/Tiên tri/Bảo vệ/Pháp sư), `CURSE` (bước Sói nguyền), `WITCH_ACTION` (bước Phù thủy); gửi sai lượt → `ACTION_NOT_ALLOWED`. `WOLF_CHAT` dùng được cả đêm.
- Phù thủy được gọi sau bước Sói nguyền nên thấy mục tiêu của bầy ngay (`constraints.bittenId`, chỉ khi còn bình cứu; hết bình cứu thì `null`, Phù thủy không biết ai bị cắn); Phù thủy được gửi `WITCH_ACTION` lại nhiều lần trong bước của mình, lần cuối ghi đè lần trước. Bảo vệ được gọi **sau** Phù thủy nên không ảnh hưởng gì tới thông tin Phù thủy nhận.
- Số liệu "đêm" giữ nguyên: `day` tăng ở bước đầu tiên của mỗi đêm; kết quả (`SEER_RESULT`, `NIGHT_RESULT`) chỉ gửi sau bước cuối (vì lời nguyền có thể bị Bảo vệ/Phù thủy huỷ sau khi Tiên tri đã soi, §3.1).

### 3.1 Giải quyết đêm (theo thứ tự)

Các vai hành động tuần tự theo §3.0, không còn chọn cùng lúc. Kết quả được giải quyết một lần sau bước cuối, theo thứ tự dưới đây.

1. **Mục tiêu sói**: lựa chọn cuối cùng của mỗi Sói còn sống, ai được chọn nhiều nhất thì bị cắn (Kam chốt 04/12). Không Sói nào chọn → không ai bị cắn. Bầy thấy lựa chọn của nhau qua `WOLF_TARGETS`.
   - **Hoà** (Kam chốt 04/12, khác treo cổ): người **đạt mức phiếu cao nhất đó sớm hơn** bị cắn. Server ghi thời điểm mỗi người lên từng mức phiếu; bị mất phiếu rồi đạt lại mức đó thì tính thời điểm mới, còn tụt xuống từ mức cao hơn thì giữ thời điểm đã đạt mức thấp hơn (vì vẫn ở mức đó liên tục).
   - Ví dụ 1: A đạt 2 phiếu, sau đó B đạt 2 phiếu → A bị cắn.
   - Ví dụ 2: A 2 phiếu, B 2 phiếu, rồi hai Sói chọn A chuyển sang C (C đạt 2 phiếu sau B) → B bị cắn.
   - Ví dụ 3: A 3 phiếu, B 1 phiếu, rồi một Sói chuyển từ A sang B → A và B cùng 2, A giữ 2 phiếu từ trước nên A bị cắn. Sói nguyền quyết định giết hay nguyền ở bước riêng (§3.0).
2. **Bảo vệ**: bảo vệ đúng mục tiêu → mục tiêu an toàn.
3. **Phù thủy**: bình cứu cứu mục tiêu bị cắn; bình độc giết người được chọn (Bảo vệ không chặn được).
4. **Nguyền**: mục tiêu bị nguyền và không được cứu → đổi vai thành Sói, không chết.
5. **Tiên tri**: gửi `SEER_RESULT` (kể cả nếu Tiên tri chết đêm đó). Kết quả tính theo vai **sau** bước nguyền.
6. **Pháp sư**: ghi người bị câm cho ban ngày sắp tới (người đó chết đêm nay thì không còn ý nghĩa).
7. Áp dụng cái chết → `NIGHT_RESULT` (chỉ có người chết; người bị câm được báo riêng, §1 Pháp sư câm lặng).
8. Có Thợ săn vừa chết → pha `HUNTER_SHOT` (15s) trước khi sang pha tiếp theo.

Không chọn trước khi hết giờ = bỏ lượt.

`HUNTER_SHOT` cũng chạy sau `VOTE_RESULT` nếu người bị treo là Thợ săn. Người bị Thợ săn bắn chết luôn, không ai cứu được. Kiểm tra thắng thua sau `HUNTER_SHOT`.

### 3.2 Bỏ phiếu ban ngày
- Chỉ người sống và không bị câm được bầu. Được bầu trắng (`targetId: null`). Người bị câm vẫn có thể bị bầu loại.
- Người bị câm gửi `VOTE` → server từ chối với lỗi `PLAYER_SILENCED`. `VOTE_PROGRESS.aliveCount` là **toàn bộ người còn sống** (để không lộ ai bị câm); vote không kết thúc sớm, và không có trong `VOTE_RESULT.tally`. Không có ngưỡng đa số: chỉ so số phiếu giữa các phiếu đã bỏ (nhiều nhất bị loại, hoà → không ai).
- Người nhiều phiếu nhất bị loại. **Hoà hoặc phiếu trắng nhiều nhất → không ai bị loại.** Lời dẫn `VOTE_NONE`: "Hoà phiếu, không ai bị treo cổ hôm nay." khi hai người trở lên đồng số phiếu cao nhất; các trường hợp còn lại (phiếu trắng nhiều nhất, không ai bầu) là "Không ai bị treo cổ hôm nay."
- **Phiếu công khai ngay khi bầu** (Kam chốt 05/12): mỗi lần có người bỏ hoặc đổi phiếu, cả phòng (người chơi, người chết, khán giả) thấy ai đang bầu ai qua `VOTE_TARGETS`; FE hiện avatar người bầu trên ô người bị chọn. Đổi phiếu được tới hết giờ, phiếu cuối có hiệu lực. `VOTE_RESULT` vẫn chốt kết quả.

### 3.3 Điều kiện thắng (kiểm tra vào **cuối mỗi pha**)
Điều kiện được xét khi một pha kết thúc, trước khi sang pha tiếp theo. Trên thực tế chỉ có thể đổi sau `DAY_ANNOUNCE` (đã áp cái chết ban đêm), sau `VOTE_RESULT`, hoặc khi có người rời phòng (xét ở cuối pha đang chạy).
- Không còn sói sống → **Dân thắng**.
- Số sói sống ≥ số người sống không phải sói → **Sói thắng**. Kẻ phản bội nằm trong "người không phải sói": ví dụ còn 4 Dân + Kẻ phản bội thì cần 5 Sói sống. Hết Sói thì Dân thắng dù Kẻ phản bội còn sống.

## 4. Người chết, rời phòng, mất kết nối
- Người chết: ở lại xem, **luôn bị tắt mic**, không hành động, không bầu. Nghe được âm thanh ban ngày; ban đêm không nghe gì.
- Rời phòng giữa ván (`leave`): coi như chết (`PLAYER_DIED` với `cause: LEFT`), trạng thái `LEFT`, **vai vẫn giấu** tới hết ván. Thợ săn rời thì không được bắn. Vào lại (`join`) trong lúc ván còn chạy → làm khán giả (§4.2).
- Đóng tab/trình duyệt (Kam chốt 04/12, nới lên 60 giây ngày 05/12 để mất mạng, khoá màn hình điện thoại hay tunnel chập chờn vẫn giữ chỗ và vai): mất **mọi** kết nối WS quá **60 giây** trong lúc phòng đang chơi → coi như rời phòng (như trên). Tải lại trang (F5) hoặc có mạng lại trong 60 giây thì FE tự nối lại và lấy `ROOM_SNAPSHOT`, giữ nguyên vai. Trong 60 giây đó vẫn ở trong ván; không gửi action thì coi như bỏ lượt. Ở LOBBY mất kết nối không bị loại.
- Quản trò là người rời → quản trò `AUTO` của hệ thống dẫn tiếp (§1.1).
- Chủ phòng (không phải quản trò, hoặc cả hai) rời → người kế tiếp trong danh sách thành viên (theo thứ tự vào phòng) thành chủ phòng; khi quản trò `AUTO` thì chủ phòng mới có quyền `SKIP_DISCUSSION`.

### 4.0 Quản lý phòng (Kam 05/12)

- **Chơi lại ngay**: hết ván (`ENDED`), chủ phòng hoặc quản trò bấm "Chơi lại" → cả phòng về LOBBY ngay, giữ nguyên cài đặt và số vai, chủ phòng bấm Bắt đầu là có ván mới. Không bấm thì sau 15 giây cũng tự về.
- **Mời ra (kick)**: chủ phòng mời một thành viên ra khi đang ở LOBBY. Người đó không vào lại phòng này được.
- **Khoá phòng**: chủ phòng khoá/mở bất cứ lúc nào. Phòng khoá thì người ngoài không vào được, kể cả làm khán giả; thành viên vẫn F5 vào lại được.
- **Đổi quản trò giữa ván**: §1.1.
- **Thả emoji** lên avatar của mình: cùng quyền với chat kênh chung (bảng dưới), nên ban đêm không ai thả được và không lộ ai đang thức.

### 4.3 Bot chơi thử (Kam 05/12)

Để chơi một mình hoặc đủ 8 người, chủ phòng thêm bot ở LOBBY. Bot là người chơi giả do server điều khiển, không AI:

- Theo đúng luật như người thật: mỗi pha, sau 1,5–4,5 giây "suy nghĩ", bot gửi đúng loại lệnh của vai qua engine (lấy thẻ, Sói cắn, Tiên tri soi, Bảo vệ che, Pháp sư câm, Phù thủy cứu/độc/bỏ qua, Thợ săn bắn, bỏ phiếu). Lựa chọn ngẫu nhiên trong các mục tiêu hợp lệ, nên không che hai đêm liền, không câm cùng người hai đêm liền, bị câm thì không bầu.
- Khôn ở mức đơn giản: Sói không cắn hay treo đồng bọn, Kẻ phản bội không treo các Sói nó biết, Tiên tri không soi lại người đã soi (trừ khi đã soi hết). Sói nguyền không dùng lời nguyền. Phù thủy cứu người bị cắn một nửa số lần, thỉnh thoảng (1/4) dùng bình độc.
- Không mic, không chat, không thả emoji, không làm quản trò.

### 4.1 Chat chữ

Gửi qua STOMP `/app/rooms/{code}/chat`, tối đa 200 ký tự, phát cho cả phòng bằng sự kiện `CHAT_MESSAGE`. Không lưu lịch sử (vào sau không thấy tin cũ).

| Lúc | Ai được chat |
|---|---|
| LOBBY, ENDED | Mọi thành viên |
| Ban ngày (`DAY_*`, `VOTE_RESULT`) | Người chơi còn sống và **không bị câm**, quản trò là người. Kênh `SPECTATOR`: khán giả, người chết, quản trò là người (người bị câm cũng không chat kênh này) |
| Ban đêm và các pha còn lại | Không ai (Sói dùng `WOLF_CHAT` riêng) |

Trong ván, người chết và khán giả đọc được chat chung nhưng không gửi vào đó. Họ có **kênh chat khán giả** riêng (`channel: "SPECTATOR"`, dùng được ở mọi pha), chỉ người chết, khán giả và quản trò là người đọc được, người chơi còn sống không thấy. Gửi khi không được phép → lỗi `CHAT_NOT_ALLOWED`.

### 4.2 Khán giả

- Ai vào phòng khi ván đã bắt đầu (kể cả người vừa rời ván rồi vào lại) thành **khán giả**. Mật khẩu phòng vẫn áp dụng. Khán giả không tính vào `maxPlayers`, tối đa 20 khán giả mỗi phòng (`ROOM_FULL` nếu vượt).
- Khán giả thấy **đầy đủ thông tin** (Kam chốt 03/12): vai của mọi người chơi ngay từ khi vào, lựa chọn ban đêm, (trừ việc Tiên tri soi ai, Kam 09/12: chỉ Tiên tri và quản trò là người biết), người bị câm, cùng mọi thứ công khai. Nhận qua `SPECTATOR_VIEW` (giống `NARRATOR_VIEW`).
- Để không lộ cho người chơi: khán giả **luôn tắt mic** và chỉ chat trong kênh khán giả (`SPECTATOR`); người chơi còn sống không bao giờ nhận kênh này. Người chết cũng ở kênh khán giả nhưng **không** nhận `SPECTATOR_VIEW` (vẫn chỉ thấy thông tin công khai).
- Khán giả nghe: như người chết (nghe ban ngày, không nghe ban đêm).
- Khi ván kết thúc và phòng về LOBBY, khán giả thành thành viên bình thường nếu còn chỗ (theo thứ tự vào), người còn lại vẫn là khán giả.

## 5. Quy tắc âm thanh theo pha (LiveKit)

| Pha | Người sống (không phải sói) | Sói sống | Người chết / khán giả | Quản trò là người |
|---|---|---|---|---|
| LOBBY, ROLE_REVEAL, ENDED | nói + nghe tất cả | như dân | nói + nghe (LOBBY/ENDED) | nói + nghe |
| NIGHT | tắt mic, không nghe | nói + nghe **chỉ sói** | tắt mic, không nghe | nói + nghe ở cả hai kênh |
| DAY_* , VOTE_RESULT | nói + nghe (người bị câm: **tắt mic**, vẫn nghe) | nói + nghe (bị câm: tắt mic) | tắt mic, nghe | nói + nghe |

Sói nguyền ở kênh Sói như mọi Sói. Người bị nguyền vào kênh Sói từ đêm sau (nhận lại `ROLE_ASSIGNED` với vai mới và đồng bọn, rồi lấy token `wolfRoom`).

Hiện thực: kênh chung `room-{code}` + kênh Sói `room-{code}-wolves`, quyền đặt bởi server (chi tiết `infra/README.md` §2). Chỉ có audio; ảnh đại diện hiển thị thay video.

## 6. Dữ liệu live trong Redis

`room:{code}` (Room), `game:{code}` (GameState), `user:{id}:room`, `pwfail:{code}:{userId}`. Cấu trúc đúng nhất là code: `room/Room.java`, `game/GameState.java`. TTL 2 giờ, gia hạn mỗi lần ghi.

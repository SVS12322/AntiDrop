# AntiDrop

Plugin chống vứt nhầm item MMOItems. Thay vì chặn vĩnh viễn như anti-drop của MMOItems,
plugin chỉ bắt người chơi xác nhận bằng **Q 2 lần**:

1. **Q lần 1**: item không bị vứt, plugin hiện cảnh báo.
2. **Q lần 2** trong thời gian cấu hình: item được vứt ra ngoài bình thường.

Riêng người chơi **Bedrock/PE** (Floodgate/Geyser):

- **Bấm Q**: dùng `bedrock-confirm-mode` (mặc định `Q2` giống PC).
- **Kéo-thả item ra ngoài inventory**: plugin lấy item và hiện **form xác nhận một lần**
  (2 nút lớn **XÁC NHẬN VỨT** / **HỦY**), không cần kéo lại nhiều lần.
  Nếu form không khả dụng, plugin dùng GUI rương làm dự phòng.

Nhờ vậy thành viên vẫn có thể vứt đồ cho người khác dùng mà không cần `/trade`
hoặc bỏ vào rương.

## Đã gỡ anti-drop của MMOItems

- Đã xóa **261 dòng** `disable-droping: true` trên **19 type** trong
  `plugins/MMOItems/item/*.yml`.
- Đã đổi các dòng lore cũ `(Không thể rơi)` thành `(Q 2 lần để vứt)`.
- Backup trước khi sửa:
  `plugins/MMOItems/item_backup_before_antidrop_<timestamp>.zip`.
- Item **đã tồn tại** vẫn có thể còn NBT anti-drop cũ. Plugin sẽ tự gỡ khi người chơi
  Q lần 2, hoặc admin chạy `/antidrop clean <player>` để gỡ ngay trong inventory /
  ender chest / item trên tay.
- Các type **không** nằm trong `protected-types` sẽ được vứt tự do, không hỏi xác nhận.

## Yêu cầu

- Paper/Purpur 1.21.4 (hoặc API tương thích)
- MMOItems 6.10.1 (đã test với bản server đang dùng)

## Cài đặt

1. Build hoặc lấy file `AntiDrop-1.0.0.jar`.
2. Bỏ vào thư mục `plugins/`.
3. Khởi động lại server.
4. Chỉnh `plugins/AntiDrop/config.yml` nếu cần, sau đó dùng `/antidrop reload`.

## Cấu hình chính

```yml
protected-types:
  - ARMOR
  - TOOL
  - SWORD
  # ...

include-subtypes: true
confirm-window-seconds: 3
prevent-container-drop: true
bedrock-confirm-mode: FORM
disabled-worlds: []
bypass-permission: "antidrop.bypass"
drop-pickup-delay-ticks: 40
drop-forward-velocity: 0.45
drop-upward-velocity: 0.25
```

- `protected-types`: danh sách type MMOItems bị bảo vệ. Type không có trong danh sách
  sẽ được vứt tự do.
- `include-subtypes`: type custom có `parent` thuộc danh sách trên cũng được bảo vệ
  (ví dụ `GIAPEVENT` có `parent: ARMOR`).
- `confirm-window-seconds`: thời gian để bấm Q lần 2.
- `prevent-container-drop`: chặn cả trường hợp mở inventory/rương rồi bấm Q.
- `bedrock-confirm-mode`: `FORM` (khuyến nghị cho PE), `Q2` (giống PC) hoặc `GUI`.
  `FORM` hiện cho cả Q, giữ item trên hotbar và kéo-thả ra ngoài inventory;
  không bị tự động vứt khi giữ item.
- `disabled-worlds`: các world không áp dụng.
- `bypass-permission`: quyền bỏ qua xác nhận, để `""` nếu không muốn dùng.
- `drop-pickup-delay-ticks`: khóa nhặt item sau khi vứt (mặc định 40 tick = 2 giây),
  tránh PE nhặt lại ngay.
- `drop-forward-velocity` / `drop-upward-velocity`: lực ném item ra trước và lên trên.
- `bypass-when-inventory-full`: khi storage đầy, cho vứt luôn không cần xác nhận
  để tránh item bị kẹt và mất khi crash.
- `save-cursor-on-quit`: trả item đang cầm trên cursor về inventory/ender chest
  khi player thoát, tránh mất item.
- `item-update-mode`: `REFORGE` (reforge theo template) hoặc `CLEAN` (chỉ gỡ anti-drop).
- `auto-update-on-join`: tự cập nhật item khi player vào server.
- `update-on-join-delay-ticks`: chờ bao lâu sau khi join rồi mới cập nhật.
- `notify-on-join-update`: báo cho player biết đã cập nhật bao nhiêu item.

Khi `REFORGE`, plugin dùng đúng `MMOItemReforger` và `item-revision.keep-data`
trong config MMOItems. Muốn thay đổi skin/name/tier có ghi đè hay không, chỉnh các mục
`keep-data` tương ứng bên MMOItems.

## Lệnh và quyền

| Lệnh | Quyền | Mô tả |
| --- | --- | --- |
| `/antidrop reload` | `antidrop.admin` | Reload `config.yml` |
| `/antidrop update` | `antidrop.admin` | Reforge item theo template MMOItems mới nhất |
| `/antidrop update <player>` | `antidrop.admin` | Reforge item cho player |
| `/antidrop update all` | `antidrop.admin` | Reforge item cho tất cả player online |
| `/antidrop clean ...` | `antidrop.admin` | Chỉ gỡ anti-drop + sửa lore, không reforge |
| | `antidrop.bypass` | Vứt item được bảo vệ mà không cần xác nhận |

## Build

Yêu cầu JDK 21.

```bash
# Windows
gradlew.bat build

# Linux/macOS
./gradlew build
```

File jar nằm trong `build/libs/`.
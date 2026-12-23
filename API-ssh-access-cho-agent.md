# API báo địa chỉ SSH của VM (dành cho đội agent)

Agent báo cho server **địa chỉ để người thuê SSH vào VM** (ví dụ địa chỉ tailcat). Server lưu lại và hiển thị lệnh kết nối trong hộp **Kết nối** trên web của người thuê.

Hướng gọi giống các API agent khác: **agent → server**. Server không gọi xuống agent.

```text
Máy cho thuê                                              Server
VM :22 ◄── tailcat serve ── agent ── POST /api/v1/agent/vms/{vmId}/ssh-access ──► lưu vào VM
                                                                                     │
Người thuê: tailcat forward <địa chỉ> 2222:22 ; ssh -p 2222 user@127.0.0.1 ◄── hộp "Kết nối" trên web
```

## Endpoint

```
POST /api/v1/agent/vms/{vmId}/ssh-access
Content-Type: application/json
Authorization: Bearer <token>
```

| Phần | Giá trị |
| --- | --- |
| `{vmId}` | UUID của VM — chính là `vm_id` trong lệnh `CREATE_VM` agent đã nhận (cũng là UUID máy trong VirtualBox/libvirt) |
| Xác thực | Giống `heartbeat` / `commands/claim`: gọi thẳng server thì dùng access token dài hạn; đi qua Agent Gateway thì dùng JWT ngắn hạn lấy từ `POST /session` (gateway đã có route `/api/v1/agent/vms/*/ssh-access`) |
| Quyền | Chỉ báo được cho VM **đang nằm trên chính máy cho thuê của agent đó** và chưa bị xóa |
| Thành công | `204 No Content`, không có body |

## Body

| Trường | Kiểu | Bắt buộc | Ý nghĩa |
| --- | --- | --- | --- |
| `type` | `"TAILCAT"` \| `"DIRECT"` \| `"NONE"` | Có | Loại địa chỉ. `NONE` = xóa địa chỉ hiện có |
| `address` | string, ≤ 255 | Có với TAILCAT/DIRECT | TAILCAT: địa chỉ tailcat in ra bởi `tailcat serve` (vd. `tcomFwW…`). DIRECT: hostname hoặc IP |
| `port` | int 1–65535 | TAILCAT: không (mặc định `22`). DIRECT: **có** | TAILCAT: cổng **phía VM** mà tailcat chuyển tiếp (người thuê sẽ chạy `tailcat forward <address> 2222:<port>`). DIRECT: cổng để `ssh -p` |

Ràng buộc định dạng (sai → `400`):

- TAILCAT `address`: regex `^tc[A-Za-z0-9_-]{16,250}$` (tiền tố `tc` + base64url). Gửi đúng chuỗi tailcat in ra, đã `trim`.
- DIRECT `address`: hostname (`^[A-Za-z0-9]([A-Za-z0-9.-]{0,252}[A-Za-z0-9])?$`) hoặc IPv6 dạng hex có `:`. Không có khoảng trắng, không có `user@`, không có cổng.

### Ví dụ

Báo địa chỉ tailcat (VM SSH ở cổng 22):

```json
{ "type": "TAILCAT", "address": "tcomFwWCCcjS5nKNqAod034nWoJZW0LZqDhhC8U_dKdnDRYQ8uNGFpGQEu", "port": 22 }
```

Báo địa chỉ trực tiếp (vd. đã mở cổng 22105 của máy cho thuê vào VM):

```json
{ "type": "DIRECT", "address": "provider-01.example.com", "port": 22105 }
```

Xóa địa chỉ (tailcat đã dừng, VM tắt…):

```json
{ "type": "NONE" }
```

curl để thử:

```bash
curl -i -X POST "https://<server>/api/v1/agent/vms/<vm-uuid>/ssh-access" \
  -H "Authorization: Bearer <access-token>" -H "Content-Type: application/json" \
  -d '{"type":"TAILCAT","address":"tc...","port":22}'
```

## Mã lỗi

Body lỗi luôn có dạng `{"code": "...", "message": "..."}` (giống các API agent khác).

| HTTP | `code` | Khi nào | Agent nên làm |
| --- | --- | --- | --- |
| 204 | — | Đã lưu / đã xóa | — |
| 400 | `INVALID_REQUEST` | Thiếu `type`, địa chỉ sai định dạng, DIRECT thiếu `port`, `vmId` không phải UUID, JSON hỏng | Không retry; ghi log lỗi (lỗi code) |
| 401 | `UNAUTHORIZED` | Thiếu/sai token | Xử lý như các API khác (lấy lại session nếu dùng gateway) |
| 403 | `FORBIDDEN` | Bật chế độ gateway nhưng gọi thẳng server | Gọi qua gateway |
| 404 | `NOT_FOUND` | VM không tồn tại, đã xóa, hoặc thuộc máy cho thuê khác | Không retry; dừng tailcat của VM đó |
| 5xx / lỗi mạng | — | Server tạm lỗi | Retry có backoff (giống `result`) |

## Ngữ nghĩa

- **Ghi đè (idempotent):** mỗi lần gọi thay toàn bộ địa chỉ cũ của VM. Gọi lặp lại cùng nội dung là an toàn.
- **Server tự xóa** địa chỉ khi VM bị xóa. Khi VM chỉ **tắt**, server **không** tự xóa — agent phải gửi `NONE` nếu đường vào không còn dùng được.
- **Bảo mật:** địa chỉ tailcat giống chìa khóa vào VM. Server chỉ trả nó cho chủ VM và admin, không ghi vào nhật ký thao tác. Agent cũng **không ghi địa chỉ đầy đủ ra log**.
- Người thuê vẫn cần private key khớp SSH public key đã nhập khi tạo VM; tailcat chỉ mở đường mạng.

## Gợi ý luồng trong agent (tailcat)

Tham khảo README: https://github.com/tailscale/tailcat

1. **Sau khi `CREATE_VM` / `START_VM` thành công** (VM RUNNING):
   - Mở đường từ máy cho thuê vào cổng 22 của VM:
     - VirtualBox (NAT): thêm rule `natpf1`, vd. `127.0.0.1:<cổng-riêng-của-VM>` → guest `22`.
     - KVM/libvirt: dùng thẳng IP của VM trên `virbr0`.
   - Chạy `tailcat serve` trỏ tới đích đó, vd. `tailcat serve 22:127.0.0.1:<cổng-riêng-của-VM>` (VirtualBox) hoặc `tailcat serve 22:<ip-VM>:22` (KVM).
   - Đọc dòng tailcat in ra (`Server listening with new address: tc…`), lấy địa chỉ `tc…`.
   - Gọi API với `{"type":"TAILCAT","address":"tc…","port":22}`. `port` ở đây là **cổng phía tailcat serve** (số đứng trước dấu `:` trong mapping), người thuê sẽ forward tới cổng đó.
2. **Khi `STOP_VM` / `DELETE_VM`**, hoặc tiến trình tailcat chết: dừng tailcat, gửi `{"type":"NONE"}` (với DELETE có thể bỏ qua vì server tự xóa, nhưng gửi cũng không sao).
3. **Agent khởi động lại:** địa chỉ tailcat mặc định đổi mỗi lần chạy (key tạm), nên chạy lại `tailcat serve` cho các VM đang RUNNING và gửi địa chỉ mới. Muốn địa chỉ cố định thì dùng key lưu sẵn (`tailcat genkey`, `tailcat serve --key=<tên>`), mỗi VM một key; nhưng ai từng có địa chỉ sẽ vào được mãi, nên chỉ dùng kèm `--allow` hoặc khi đã cân nhắc.
4. **Bộ cài agent** cần cài thêm binary `tailcat` (Windows + Linux) hoặc agent tự tải.

## Phía người thuê sẽ thấy gì

Với `TAILCAT` (port 22), hộp **Kết nối** hiện:

```bash
tailcat forward tcomFwW... 2222:22        # để cửa sổ này mở
ssh -i ~/.ssh/id_ed25519 -p 2222 ubuntu@127.0.0.1
```

Với `DIRECT`:

```bash
ssh -i ~/.ssh/id_ed25519 -p 22105 ubuntu@provider-01.example.com
```

## API liên quan (không dành cho agent)

- `GET /api/vms`, `GET /api/vms/{id}` (người thuê) và `GET /api/admin/vms` trả thêm trường:
  `"ssh_access": {"type":"TAILCAT","address":"tc…","port":22,"updated_at":"…"}` hoặc `null`.
- Admin đặt/xóa tay: `PUT /api/admin/vms/{vmId}/ssh-access` (cùng body), `DELETE /api/admin/vms/{vmId}/ssh-access`. Dùng khi agent chưa hỗ trợ.

Mã nguồn phía server: `cockpit-server/src/main/java/com/cloudcockpit/server/compute/VmAccessService.java`, endpoint trong `agent/AgentController.java`, migration `V7__vm_ssh_access.sql`.

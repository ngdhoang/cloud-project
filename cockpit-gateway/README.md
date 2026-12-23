# cockpit-gateway — Agent Gateway

Service Spring Cloud Gateway đứng giữa agent trên máy cho thuê (`provider-ragent`) và server (`cockpit-server`). Web admin không đi qua gateway.

```text
agent ──HTTPS──► Agent Gateway :18081 ──HTTP──► cockpit-server :18080
  │                 ├─ kiểm tra JWT agent              ▲
  │                 ├─ rate limit (Redis)               │ X-Gateway-Secret + X-Agent-Provider
  │                 └─ WebSocket /api/v1/agent/ws       │
  └──── WSS ◄──── "command_available" ◄── Redis Pub/Sub ◄── server publish khi có command mới
```

## Gateway làm gì

| Việc | Chi tiết |
| --- | --- |
| Xác thực | `/register`, `/session`: chuyển nguyên token cho server kiểm tra. Các API khác: bắt buộc JWT agent (HS256, `iss=cloud-cockpit-agent`, `typ=agent`, hạn 15 phút), kiểm tra bằng khóa chung, không tra DB |
| Chặn giả mạo | Xoá `X-Gateway-Secret`, `X-Agent-Provider` do phía ngoài gửi; tự gắn lại sau khi kiểm tra JWT |
| Rate limit | `/register`, `/session`: 1 request/giây theo IP (dồn tối đa 10). API khác: 10 request/giây theo agent (dồn tối đa 30). Vượt → HTTP 429 |
| Giới hạn body | 64 KB cho `/register`, `/session`; 2 MB cho API khác. Vượt → HTTP 413 |
| Timeout | Kết nối server 5 giây; chờ phản hồi 30 giây (`/register`) / 15 giây (API khác) |
| Đẩy lệnh | WebSocket `GET /api/v1/agent/ws`: gửi `{"type":"command_available"}` khi server có command mới, ping mỗi 25 giây, đóng (mã 4001) khi JWT hết hạn để agent kết nối lại |
| Log | Mỗi request một dòng log truy cập Reactor Netty (đường dẫn, mã trạng thái, thời gian) |
| Chỉ API agent | Đường dẫn khác trả 404 |

Agent vẫn lấy lệnh bằng `POST /commands/claim`. WebSocket chỉ đánh thức agent claim ngay; mất WebSocket hoặc Redis thì agent quay về hỏi mỗi giây như cũ, không mất lệnh.

## Luồng của agent

1. `POST /api/v1/agent/register` bằng enrollment token (lần đầu) → access token dài hạn.
2. `POST /api/v1/agent/session` bằng access token → JWT 15 phút. Server không bật gateway trả 404, agent dùng thẳng access token như bản cũ.
3. Mọi API khác và WebSocket dùng JWT. Gần hết hạn hoặc bị 401 thì agent tự đổi JWT mới.

## Cấu hình (biến môi trường)

| Biến | Mặc định | Ý nghĩa |
| --- | --- | --- |
| `GATEWAY_SECRET` | (bắt buộc) | Khóa chung với server, giống `GATEWAY_SECRET` của server |
| `AGENT_SESSION_KEY` | khóa dev | Khóa HMAC base64 (≥ 32 byte) kiểm tra JWT, giống của server |
| `SERVER_URL` | `http://127.0.0.1:18080` | Địa chỉ cockpit-server |
| `REDIS_HOST` / `REDIS_PORT` | `localhost` / `56379` | Redis dùng chung với server |
| `GATEWAY_PORT` | `18081` | Cổng gateway |
| `GATEWAY_TRUSTED_PROXIES` | `1` | Số proxy đứng trước gateway để lấy IP thật từ `X-Forwarded-For`: dev = 1 (tailscale serve), bản đóng gói = 2 (tailscale serve + Caddy) |

Phía server cần: `GATEWAY_SECRET`, `AGENT_SESSION_KEY` (cùng giá trị), `GATEWAY_NOTIFY_ENABLED=true`, `REDIS_HOST`/`REDIS_PORT`. Server có `GATEWAY_SECRET` thì từ chối (403) mọi request agent không đi qua gateway.

## Chạy và kiểm thử

```powershell
$env:JAVA_HOME = "$HOME\.jdks\openjdk-26"
.\mvnw.cmd spring-boot:run
```

```powershell
.\mvnw.cmd test
```

Xem cách chạy cả hệ thống ở `..\huong-dan-start-server.md`. Bản đóng gói (`cockpit-server\deploy\build-bundle.ps1`) tự build gateway và chạy nó cùng Redis trong Docker Compose, Caddy chuyển `/api/v1/agent/*` sang gateway.

## Thứ tự nâng cấp

Agent mới chạy được với server cũ (không có gateway), nên có thể nâng cấp theo bất kỳ thứ tự nào. Agent cũ (chưa có JWT) sẽ bị gateway từ chối, nên khi bật gateway phải cập nhật agent trên mọi máy cho thuê.

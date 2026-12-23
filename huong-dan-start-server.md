# Hướng dẫn start server Cloud Cockpit (bản dev trên laptop)

Chạy server trên laptop này để web dùng được và các máy cho thuê (agent) kết nối vào qua Tailscale.

```text
Máy cho thuê (agent) --HTTPS Tailscale--> https://ngdhoang.taild93e70.ts.net
                                            /api/v1/agent -> Agent Gateway   127.0.0.1:18081 --> server 18080
                                            /             -> server Spring Boot  127.0.0.1:18080
                                            /images       -> image server         127.0.0.1:8999
Trình duyệt trên laptop -----------------> http://localhost:5173 (web Vite, gọi API ở 18080)
Server -----------------------------------> PostgreSQL trong Docker (cockpit-db, cổng 55433)
Server --(command mới)--> Redis (cockpit-redis, 56379) --> Agent Gateway --(WebSocket)--> agent
```

Agent chỉ nói chuyện với server qua **Agent Gateway** (`cockpit-gateway`): gateway kiểm tra JWT của agent, giới hạn tần suất, và đẩy lệnh mới xuống agent qua WebSocket. Server từ chối mọi request agent không đi qua gateway.

| Thành phần | Ở đâu | Cổng |
| --- | --- | --- |
| Database | Docker container `cockpit-db` (dữ liệu trong volume `cockpit-server_cockpit-db-data`) | 55433 |
| Redis | Docker container `cockpit-redis` (không lưu dữ liệu) | 56379 |
| Server | `cloud-project\cockpit-server` | 18080 |
| Agent Gateway | `cloud-project\cockpit-gateway` | 18081 |
| Web | `cloud-project\cockpit-web` | 5173 |
| Image server | `C:\CloudCockpit\images` (`index.json` + `ubuntu-24-golden.qcow2`) | 8999 |
| HTTPS công khai trong tailnet | `tailscale serve` | 443 |

## Chạy ở đâu

- **Máy:** tất cả các lệnh trong file này chạy trên **laptop** (máy làm server, tên Tailscale `ngdhoang`). Không chạy gì trên máy cho thuê, trừ dòng cuối của bảng lỗi.
- **Cửa sổ lệnh:** **PowerShell** thường của Windows, không cần Run as Administrator. Mở bằng: bấm phím Windows, gõ `PowerShell`, Enter. Hoặc dùng Windows Terminal, hay tab Terminal trong Claude desktop.
- **Không chạy trong WSL** (Ubuntu): các lệnh ở đây là lệnh Windows (`.\mvnw.cmd`, `npm.cmd`, `curl.exe`, đường dẫn `C:\...`).
- **Cần 5 cửa sổ (hoặc 5 tab) PowerShell**, vì server, gateway, web và image server chạy liên tục và chiếm cửa sổ của nó:

| Cửa sổ | Chạy | Đóng được không |
| --- | --- | --- |
| 1 | Bước 1 (database, Redis), bước 5, bước 6 — lệnh chạy xong là xong | Được, dùng tiếp cho các lệnh kiểm tra |
| 2 | Bước 2 — server | **Không**, đóng là server tắt |
| 3 | Bước 2b — Agent Gateway | **Không**, đóng là các máy cho thuê mất kết nối |
| 4 | Bước 3 — web | **Không**, đóng là web tắt |
| 5 | Bước 4 — image server | **Không**, đóng là image server tắt |

## Chuẩn bị một lần: khóa của Agent Gateway

Server và gateway phải dùng chung 2 khóa. Tạo một lần và lưu vào biến môi trường của user Windows (các cửa sổ PowerShell mở **sau** lệnh này mới thấy):

```powershell
$rng = [Security.Cryptography.RandomNumberGenerator]::Create(); $a = New-Object byte[] 30; $b = New-Object byte[] 48; $rng.GetBytes($a); $rng.GetBytes($b)
[Environment]::SetEnvironmentVariable('GATEWAY_SECRET', [Convert]::ToBase64String($a), 'User')
[Environment]::SetEnvironmentVariable('AGENT_SESSION_KEY', [Convert]::ToBase64String($b), 'User')
```

- `GATEWAY_SECRET`: gateway gửi kèm mỗi request; server chỉ nhận request agent có khóa này.
- `AGENT_SESSION_KEY`: khóa ký JWT ngắn hạn (15 phút) cấp cho agent.

Không đặt `GATEWAY_SECRET` thì server chạy như cũ (agent gọi thẳng server, không có gateway).

## Chuẩn bị (mỗi lần bật máy)

- Mở **Docker Desktop** và chờ đến khi nó báo đang chạy.
- **Tailscale** đã đăng nhập (biểu tượng ở khay hệ thống báo Connected).

## Bước 1: Database và Redis

```powershell
docker start cockpit-db
```

Redis lần đầu tạo bằng compose, các lần sau chỉ cần `docker start`:

```powershell
cd C:\Users\ngdhoang\OneDrive\Document\cloud-project\cockpit-server
docker compose up -d redis
```

```powershell
docker start cockpit-redis
```

Kiểm tra: `docker ps` có `cockpit-db` trạng thái `Up ... (healthy)` và `cockpit-redis` trạng thái `Up`.

## Bước 2: Server (để cửa sổ này mở)

```powershell
cd C:\Users\ngdhoang\OneDrive\Document\cloud-project\cockpit-server
$env:JAVA_HOME = "$HOME\.jdks\openjdk-26"
$env:GATEWAY_NOTIFY_ENABLED = "true"
.\mvnw.cmd spring-boot:run
```

Chờ đến dòng `Started CockpitServerApplication`. Kiểm tra ở cửa sổ khác:

```powershell
curl.exe http://127.0.0.1:18080/actuator/health
```

Kết quả đúng: `{"status":"UP"...}`.

## Bước 2b: Agent Gateway (cửa sổ khác, để mở)

```powershell
cd C:\Users\ngdhoang\OneDrive\Document\cloud-project\cockpit-gateway
$env:JAVA_HOME = "$HOME\.jdks\openjdk-26"
.\mvnw.cmd spring-boot:run
```

Chờ đến dòng `Listening for new commands on Redis channel cockpit:agent:commands`. Kiểm tra:

```powershell
curl.exe http://127.0.0.1:18081/actuator/health
```

Gateway báo lỗi `Thiếu gateway.secret` nghĩa là cửa sổ này mở trước khi chạy phần **Chuẩn bị một lần**: đóng và mở cửa sổ mới.

## Bước 3: Web (cửa sổ khác, để mở)

```powershell
cd C:\Users\ngdhoang\OneDrive\Document\cloud-project\cockpit-web
npm.cmd run dev
```

Mở http://localhost:5173. Tài khoản admin dev: `admin / admin123`.

Dùng `npm.cmd` thay cho `npm`: PowerShell trên máy này chặn chạy script `.ps1` nên lệnh `npm` báo lỗi *running scripts is disabled*. Nhớ `cd` vào `cockpit-web` trước, nếu không npm báo `ENOENT ... package.json`.

## Bước 4: Image server (cửa sổ khác, để mở)

```powershell
python -m http.server 8999 --bind 127.0.0.1 --directory C:\CloudCockpit\images
```

Kiểm tra: `curl.exe http://127.0.0.1:8999/index.json` trả về danh sách có `ubuntu-24-golden`.

Agent tải golden image từ đây (lần đầu cài agent, hoặc khi máy cho thuê chưa có image). Cứ để chạy cùng server cho chắc.

## Bước 5: Mở HTTPS qua Tailscale

Cấu hình `tailscale serve` được lưu lại sau khi khởi động lại máy, nên thường không phải chạy lại. Xem cấu hình hiện tại:

```powershell
tailscale serve status
```

Phải có đủ 3 dòng:

```text
https://ngdhoang.taild93e70.ts.net (tailnet only)
|-- /              proxy http://127.0.0.1:18080
|-- /api/v1/agent  proxy http://127.0.0.1:18081/api/v1/agent
|-- /images        proxy http://127.0.0.1:8999
```

Nếu thiếu (ví dụ sau khi chạy `tailscale serve reset`, hoặc lần đầu dùng gateway), chạy:

```powershell
tailscale serve --bg --https=443 http://127.0.0.1:18080
tailscale serve --bg --https=443 --set-path /api/v1/agent http://127.0.0.1:18081/api/v1/agent
tailscale serve --bg --https=443 --set-path /images http://127.0.0.1:8999
```

Nếu PowerShell báo không tìm thấy `tailscale`, dùng đường dẫn đầy đủ `& "C:\Program Files\Tailscale\tailscale.exe" ...`.

## Bước 6: Kiểm tra từ ngoài vào

```powershell
curl.exe https://ngdhoang.taild93e70.ts.net/actuator/health
curl.exe https://ngdhoang.taild93e70.ts.net/images/index.json
```

Cả hai đều phải trả về nội dung (không phải 404/timeout). Kiểm tra thêm đường của agent đã đi qua gateway:

```powershell
curl.exe -s -o NUL -w "%{http_code}" -X POST https://ngdhoang.taild93e70.ts.net/api/v1/agent/heartbeat
```

Kết quả đúng là `401` (gateway đòi JWT). Nếu ra `403` thì request đang đi thẳng vào server, thiếu dòng `/api/v1/agent` ở bước 5. Sau đó vào web admin → **Máy cho thuê**: trong khoảng 10–40 giây các máy đã cài agent sẽ chuyển về **ONLINE**.

## Dừng server

**Tắt hết bằng một lệnh** (server, web, image server, database; giữ nguyên cấu hình Tailscale), chạy trong PowerShell thường trên laptop:

```powershell
powershell -ExecutionPolicy Bypass -File C:\Users\ngdhoang\OneDrive\Document\cloud-project\stop-server.ps1
```

| Thêm tham số | Tác dụng |
| --- | --- |
| `-DryRun` | Chỉ liệt kê sẽ tắt gì, chưa tắt |
| `-KeepDb` | Giữ database và Redis chạy |
| `-Tailscale` | Tắt luôn HTTPS Tailscale (lần sau phải chạy lại bước 5) |

Script tìm tiến trình đang chiếm cổng 18080, 18081, 5173, 8999 và tắt nó, sau đó `docker stop cockpit-db cockpit-redis`. Các cửa sổ PowerShell của server/web/image server sẽ quay về dấu nhắc, đóng được.

Hoặc tắt từng phần bằng tay:

| Việc | Cách làm |
| --- | --- |
| Dừng server, web, image server | Bấm `Ctrl+C` trong từng cửa sổ |
| Dừng database (giữ nguyên dữ liệu) | `docker stop cockpit-db` |
| Tắt HTTPS Tailscale | `tailscale serve --https=443 off` |

Khi laptop tắt, ngủ, hoặc server dừng, các máy cho thuê chuyển **OFFLINE** sau 40 giây. VM đang chạy trên máy cho thuê không bị tắt. Bật lại server thì máy tự về ONLINE, không cần token mới.

## Lỗi hay gặp

| Hiện tượng | Nguyên nhân | Cách xử lý |
| --- | --- | --- |
| `npm ... running scripts is disabled` | PowerShell chặn file `npm.ps1` | Dùng `npm.cmd run dev` |
| `npm error ENOENT ... package.json` | Đang đứng sai thư mục | `cd` vào `cockpit-web` rồi chạy lại |
| Server báo lỗi kết nối database | `cockpit-db` chưa chạy hoặc Docker Desktop chưa mở | Mở Docker Desktop, `docker start cockpit-db` |
| `cockpit-db` tự dừng (`Exited (255)`) | Chạy `wsl --shutdown` hoặc Docker Desktop khởi động lại | `docker start cockpit-db`; server tự kết nối lại |
| Server báo cổng 18080 đã bị dùng | Còn một server cũ đang chạy | Đóng cửa sổ server cũ, hoặc `Get-NetTCPConnection -LocalPort 18080` để tìm PID rồi `Stop-Process -Id <PID>` |
| HTTPS Tailscale timeout | Tailscale chưa kết nối, hoặc chưa có `tailscale serve` | Kiểm tra biểu tượng Tailscale, chạy lại bước 5 |
| `/images/index.json` trả 401 | Thiếu dòng `/images` trong `tailscale serve`, request rơi vào server Spring | Chạy lệnh `--set-path /images` ở bước 5 |
| `/images/...` trả 502 | Image server (bước 4) chưa chạy | Chạy lại bước 4 |
| Máy cho thuê vẫn OFFLINE dù server UP | Agent trên máy đó đã tắt | Trên máy cho thuê (Windows): `Start-ScheduledTask -TaskName ProviderRagent` |

# Hướng dẫn cài agent Cloud Cockpit trên máy cho thuê

Dec 8, 2026 · @Nguyen Dong Hoang

## Tổng quan

Máy cho thuê chạy agent `provider-ragent`, tự đăng ký với server Cloud Cockpit bằng enrollment token rồi nhận lệnh tạo, bật, tắt, xoá VM. Cài một máy gồm 3 bước: vào mạng Tailscale, lấy token, chạy bộ cài cho Linux hoặc Windows.

```text
Máy cho thuê (agent)  --Tailscale HTTPS-->  Máy server (cloud-cockpit-server)
  provider-ragent                             https://<máy-server>.<tailnet>.ts.net
  KVM/libvirt hoặc VirtualBox                   /api/...    API điều khiển
                                                /images/... golden image
```

Server cài bằng gói `cloud-cockpit-server` phục vụ cả API lẫn golden image trên cùng một địa chỉ HTTPS của Tailscale.

## Yêu cầu máy cho thuê

Máy cho thuê cần CPU 64-bit có bật ảo hoá và đủ tài nguyên dư sau phần giữ lại cho chính máy đó. Agent giữ lại mặc định 2 CPU logic, 4 GiB RAM và 10 GiB đĩa (các trường `reserved_*` trong `agent.json`).

| Hạng mục | Linux | Windows |
| --- | --- | --- |
| Hệ điều hành | x86\_64 có systemd (Ubuntu, Debian, Fedora) | Windows 10/11 64-bit |
| Công nghệ ảo hoá | KVM + libvirt | VirtualBox |
| Phần mềm phụ | `qemu-utils`, `genisoimage` | QEMU (`qemu-img`), Windows ADK - Deployment Tools (`oscdimg`) |
| Chạy nền | Service systemd, tự chạy khi bật máy | Task Scheduler, chỉ chạy khi có người đăng nhập |
| Quyền cài | `sudo` | Administrator |
| Kết nối | Tailscale, cùng mạng với server | Tailscale, cùng mạng với server |

Kiểm tra ảo hoá đã bật:

- Linux: `ls -l /dev/kvm` phải có file này.
- Windows: Task Manager → Performance → CPU, dòng **Virtualization: Enabled**. Nếu Disabled, bật VT-x hoặc AMD-V trong BIOS.

Nên dùng Linux cho máy cho thuê lâu dài. Bản Windows phù hợp để thử, vì agent dừng khi người dùng đăng xuất.

## Bước 1: Vào mạng Tailscale

Agent chỉ gọi server qua `https://`, nên máy cho thuê phải vào cùng mạng Tailscale với máy server. Server cài bằng gói `cloud-cockpit-server` có địa chỉ dạng `https://<máy-server>.<tailnet>.ts.net`, in ra ở cuối bộ cài server.

1. Cài Tailscale:
   - Linux: `curl -fsSL https://tailscale.com/install.sh | sh` rồi `sudo tailscale up`.
   - Windows: tải ở https://tailscale.com/download/windows, cài rồi bấm **Log in** ở khay hệ thống.
2. Đăng nhập bằng tài khoản Tailscale của chủ server. Nếu máy là của người khác, chủ server tạo **auth key** (trang quản trị Tailscale → Settings → Keys) và máy đó chạy `sudo tailscale up --authkey=<key>`.
3. Kiểm tra thấy server từ máy cho thuê:

```bash
curl https://<máy-server>.<tailnet>.ts.net/actuator/health      # {"status":"UP"}
curl https://<máy-server>.<tailnet>.ts.net/images/index.json    # danh sách golden image
```

Trên Windows dùng `curl.exe` thay cho `curl`. Nếu lệnh thứ hai báo 404, máy server chưa chạy `get-ubuntu-image`.

## Bước 2: Lấy enrollment token

Mỗi máy cho thuê cần một enrollment token riêng để đăng ký lần đầu.

1. Đăng nhập web Cloud Cockpit bằng tài khoản admin.
2. Vào **Enrollment token** → tạo token mới, chép giá trị ngay (chỉ hiện một lần).
3. Gửi token cho người cài qua kênh riêng. Ai có token đều đăng ký được một máy vào hệ thống.

Sau khi đăng ký, agent lưu danh tính riêng và không cần token nữa. Token chưa dùng có thể thu hồi ở cùng trang.

## Bước 3a: Cài trên Linux

**Cài phần mềm ảo hoá** (Ubuntu/Debian):

```bash
sudo apt update
sudo apt install -y qemu-kvm qemu-utils libvirt-daemon-system libvirt-clients genisoimage
sudo systemctl enable --now libvirtd
sudo virsh -c qemu:///system net-list --all     # phải có mạng "default"
```

Nếu chưa có mạng `default`: `sudo virsh -c qemu:///system net-define /usr/share/libvirt/networks/default.xml`. Bộ cài tự bật và đặt autostart cho mạng này. Fedora dùng `dnf install qemu-kvm qemu-img libvirt libvirt-client libvirt-daemon-config-network genisoimage`.

**Build bộ cài** trên một máy Linux x86\_64 có Rust (có thể là WSL trên máy dev), tại thư mục gốc repo `provider-ragent`:

```bash
rustup target add x86_64-unknown-linux-gnu
bash _installer/linux/build.sh
```

Kết quả nằm ở `dist/linux/`: `provider-ragent-setup` (đã gói sẵn agent) và `agent.json`. Máy cho thuê không cần Rust. README của bộ cài ghi nhầm đường dẫn thành `installers/linux`.

**Cài agent** trên máy cho thuê:

1. Chép 2 file sang máy, sửa `agent.json` theo phần **Cấu hình agent.json** bên dưới.
2. Chạy bộ cài:

```bash
chmod +x provider-ragent-setup
sudo ./provider-ragent-setup
```

Bộ cài kiểm tra phần mềm, chép agent vào `/opt/provider-ragent`, tạo thư mục dữ liệu `/var/lib/libvirt/images/provider-ragent` và đăng ký service `provider-ragent`. Thư mục dữ liệu phải chưa tồn tại, nếu không bộ cài dừng lại.

| Việc | Lệnh |
| --- | --- |
| Trạng thái | `sudo systemctl status provider-ragent` |
| Xem log | `sudo journalctl -u provider-ragent -f -o cat` |
| Dừng / chạy / khởi động lại | `sudo systemctl stop` / `start` / `restart provider-ragent` |
| Gỡ agent (giữ VM và dữ liệu) | `sudo systemctl disable --now provider-ragent && sudo rm -f /etc/systemd/system/provider-ragent.service && sudo rm -rf /opt/provider-ragent` |

## Bước 3b: Cài trên Windows

**Cài phần mềm phụ:**

1. [VirtualBox](https://www.virtualbox.org/wiki/Downloads): chạy máy ảo.
2. [QEMU cho Windows](https://www.qemu.org/download/#windows): dùng `qemu-img` chuyển đổi ổ đĩa.
3. [Windows ADK](https://learn.microsoft.com/en-us/windows-hardware/get-started/adk-install): lúc cài chỉ tick **Deployment Tools** để có `oscdimg`, dùng tạo đĩa cloud-init.

Nếu máy đang bật WSL2 hoặc Hyper-V, VirtualBox vẫn chạy nhưng chậm hơn.

**Bộ cài:** repo `provider-ragent` có sẵn bản build trong `dist\windows\` gồm `provider-ragent-setup.exe` và `agent.json`. `agent.json` trong đó là cấu hình test của người build, phải sửa toàn bộ. Muốn build lại từ mã nguồn (cần Rust và Visual Studio Build Tools):

```powershell
rustup target add x86_64-pc-windows-msvc
powershell -ExecutionPolicy Bypass -File .\_installer\windows\build.ps1
```

**Cài agent** trên máy cho thuê:

1. Chép 2 file sang máy, sửa `agent.json` theo phần **Cấu hình agent.json** bên dưới.
2. Mở PowerShell bằng **Run as Administrator** trong thư mục đó và chạy `.\provider-ragent-setup.exe`.

Bộ cài chép agent vào `C:\Program Files\ProviderRagent`, tạo thư mục dữ liệu (mặc định `C:\Program Files\ProviderRagent\data`), đăng ký task `ProviderRagent` trong Task Scheduler và chạy agent. Agent tự chạy mỗi khi người dùng đó đăng nhập Windows.

| Việc | Lệnh PowerShell |
| --- | --- |
| Trạng thái | `Get-ScheduledTask -TaskName "ProviderRagent"` |
| Xem log | `Get-Content "$env:ProgramFiles\ProviderRagent\logs\agent.log" -Tail 50 -Wait` |
| Dừng / chạy | `Stop-ScheduledTask` / `Start-ScheduledTask -TaskName "ProviderRagent"` |
| Gỡ toàn bộ | `_installer\windows\uninstall-provider-ragent.ps1` (xoá cả VM và dữ liệu, nhập `DELETE` để xác nhận) |

## Cấu hình agent.json

Mẫu cho một máy cho thuê, thay `<máy-server>.<tailnet>` và token. File chứa token nên không chia sẻ công khai.

```json
{
  "data_dir": null,
  "vbox_manage": null,
  "qemu_img": null,
  "iso_generator": null,
  "control_plane_url": "https://<máy-server>.<tailnet>.ts.net",
  "image_server": "https://<máy-server>.<tailnet>.ts.net/images/",
  "enrollment_token": "<token từ bước 2>",
  "prometheus_url": "http://127.0.0.1:9090/api/v1/write",
  "monitoring_provider_id": null,
  "guest_prometheus_url": "https://192.168.122.1:9090/api/v1/write",
  "guest_allow_host_loopback": false,
  "metrics_token": null,
  "guest_metrics_token": "<chuỗi ngẫu nhiên>",
  "resource": {
    "storage_pool_gib": 100,
    "policy": {
      "cpu_overcommit": 2,
      "reserved_logical_cpus": 2,
      "reserved_memory_mib": 4096,
      "reserved_disk_gib": 10,
      "min_memory_mib": 512
    }
  }
}
```

| Trường | Ý nghĩa | Điền gì |
| --- | --- | --- |
| `control_plane_url` | Địa chỉ server | `https://<máy-server>.<tailnet>.ts.net`, bắt buộc https |
| `image_server` | Nơi tải golden image | Cùng địa chỉ, thêm `/images/` |
| `enrollment_token` | Đăng ký lần đầu | Token từ bước 2 |
| `data_dir` | Nơi lưu image và ổ đĩa VM | `null` = mặc định; đặt ổ lớn nếu cần, thư mục cha phải có sẵn, thư mục đó phải chưa có |
| `vbox_manage`, `qemu_img`, `iso_generator` | Đường dẫn công cụ (Windows) | `null` để tự tìm; điền đường dẫn nếu bộ cài báo không thấy |
| `storage_pool_gib` | Dung lượng đĩa cho VM | Nhỏ hơn chỗ trống thật của ổ chứa `data_dir` |
| `cpu_overcommit` | Số vCPU cho thuê trên mỗi CPU logic | 2 = mỗi CPU logic bán thành 2 vCPU |
| `reserved_*` | Phần giữ lại cho chính máy cho thuê | Tăng nếu máy còn dùng việc khác |
| `prometheus_url`, `guest_prometheus_url`, `*_metrics_token` | Gửi số liệu giám sát | Chưa có Prometheus: giữ như mẫu. `guest_prometheus_url` bắt buộc https nên dùng địa chỉ giả |

Tạo chuỗi ngẫu nhiên cho `guest_metrics_token`: `openssl rand -base64 32` (Linux) hoặc `[Convert]::ToBase64String((1..32 | % { Get-Random -Max 256 }))` (PowerShell). Trên Windows, đường dẫn trong JSON dùng `/` hoặc `\\`, ví dụ `"data_dir": "E:/CloudCockpit/data"`.

## Kiểm tra và xử lý lỗi

Máy đã vào hệ thống khi trang **Máy cho thuê** trên web admin hiện tên máy, trạng thái ONLINE và heartbeat vài giây trước. Service "đang chạy" chưa có nghĩa là đã đăng ký thành công, nên luôn kiểm tra trên web.

- [ ] Máy hiện ONLINE trong **Máy cho thuê**, đúng số vCPU, RAM, đĩa
- [ ] Tạo thử một VM nhỏ, trạng thái chuyển sang RUNNING (lần đầu chờ tải image \~600 MB)
- [ ] Xoá VM thử, tài nguyên của máy trở về như cũ

| Hiện tượng | Nguyên nhân hay gặp | Cách xử lý |
| --- | --- | --- |
| Log báo "Control Plane requires HTTPS" | `control_plane_url` là `http://` | Dùng địa chỉ `https://…ts.net` |
| Không kết nối được server | Máy chưa vào Tailscale, hoặc server đang tắt | Chạy lại lệnh `curl …/actuator/health` ở bước 1 |
| Đăng ký bị từ chối | Token sai, đã dùng hoặc đã thu hồi | Tạo token mới, sửa `agent.json`, khởi động lại agent |
| Bộ cài báo "Data directory already exists" | Đã cài trước đó | Sao lưu rồi xoá thư mục dữ liệu cũ, hoặc đặt `data_dir` khác |
| VM báo lỗi ngay khi tạo | Image chưa có trên image server, hoặc SSH key sai định dạng | Kiểm tra `/images/index.json`; dán đúng nội dung file `.pub` |
| Log liên tục "Cannot connect to Prometheus" | Chưa có Prometheus | Bỏ qua, không ảnh hưởng việc tạo VM |
| Máy chuyển OFFLINE | Agent dừng quá 40 giây, mất mạng, hoặc (Windows) người dùng đăng xuất | Chạy lại agent; máy tự về ONLINE, không cần token mới |

Người thuê hiện chưa SSH thẳng vào VM từ bên ngoài được, vì VM nằm trong mạng NAT của máy cho thuê. Muốn vào VM phải đi qua máy cho thuê, ví dụ `ssh -J <user>@<máy-cho-thuê> ubuntu@192.168.122.x` trên Linux.

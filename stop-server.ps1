<#
  Tắt toàn bộ server Cloud Cockpit (bản dev) trên laptop:
    - server Spring Boot (cổng 18080)
    - Agent Gateway (cổng 18081)
    - web Vite (cổng 5173)
    - image server (cổng 8999)
    - database Docker cockpit-db (dữ liệu vẫn giữ trong volume) và Redis cockpit-redis
  Mặc định KHÔNG đụng tới cấu hình tailscale serve (để lần sau bật lại không phải cấu hình).

  Cách dùng (PowerShell thường, không cần admin):
    powershell -ExecutionPolicy Bypass -File .\stop-server.ps1            # tắt hết
    powershell -ExecutionPolicy Bypass -File .\stop-server.ps1 -DryRun    # chỉ xem sẽ tắt gì
    powershell -ExecutionPolicy Bypass -File .\stop-server.ps1 -Tailscale # tắt luôn HTTPS Tailscale
    powershell -ExecutionPolicy Bypass -File .\stop-server.ps1 -KeepDb    # giữ database chạy
#>
param(
    [switch]$DryRun,
    [switch]$Tailscale,
    [switch]$KeepDb
)

$services = @(
    @{ Name = 'Server (Spring Boot)'; Port = 18080 },
    @{ Name = 'Agent Gateway';        Port = 18081 },
    @{ Name = 'Web (Vite)';           Port = 5173 },
    @{ Name = 'Image server';         Port = 8999 }
)

function Get-ListenerPids([int]$Port) {
    $conns = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
    if (-not $conns) { return @() }
    return @($conns | Select-Object -ExpandProperty OwningProcess -Unique | Where-Object { $_ -gt 4 })
}

foreach ($svc in $services) {
    $pids = Get-ListenerPids $svc.Port
    if ($pids.Count -eq 0) {
        Write-Host ("[--] {0} (cổng {1}): không chạy" -f $svc.Name, $svc.Port) -ForegroundColor DarkGray
        continue
    }
    foreach ($procId in $pids) {
        $proc = Get-Process -Id $procId -ErrorAction SilentlyContinue
        $label = if ($proc) { "$($proc.ProcessName) PID $procId" } else { "PID $procId" }
        if ($DryRun) {
            Write-Host ("[..] {0} (cổng {1}): sẽ tắt {2}" -f $svc.Name, $svc.Port, $label) -ForegroundColor Yellow
            continue
        }
        # /T: tắt cả tiến trình con (ví dụ esbuild của Vite)
        & taskkill.exe /PID $procId /T /F *> $null
        Start-Sleep -Milliseconds 300
        if (Get-Process -Id $procId -ErrorAction SilentlyContinue) {
            Write-Host ("[!!] {0} (cổng {1}): không tắt được {2}" -f $svc.Name, $svc.Port, $label) -ForegroundColor Red
        } else {
            Write-Host ("[OK] {0} (cổng {1}): đã tắt {2}" -f $svc.Name, $svc.Port, $label) -ForegroundColor Green
        }
    }
}

if ($KeepDb) {
    Write-Host "[--] Database: giữ nguyên (-KeepDb)" -ForegroundColor DarkGray
} elseif (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    Write-Host "[--] Database: không thấy lệnh docker, bỏ qua" -ForegroundColor DarkGray
} else {
    foreach ($container in @('cockpit-db', 'cockpit-redis')) {
        $running = (& docker ps --filter "name=^$container$" --format "{{.Names}}" 2>$null)
        if (-not $running) {
            Write-Host "[--] Container ${container}: không chạy" -ForegroundColor DarkGray
        } elseif ($DryRun) {
            Write-Host "[..] Container ${container}: sẽ docker stop (dữ liệu giữ nguyên)" -ForegroundColor Yellow
        } else {
            & docker stop $container *> $null
            if ($LASTEXITCODE -eq 0) {
                Write-Host "[OK] Container ${container}: đã dừng (dữ liệu giữ nguyên)" -ForegroundColor Green
            } else {
                Write-Host "[!!] Container ${container}: docker stop lỗi" -ForegroundColor Red
            }
        }
    }
}

if ($Tailscale) {
    $ts = (Get-Command tailscale -ErrorAction SilentlyContinue).Source
    if (-not $ts) { $ts = 'C:\Program Files\Tailscale\tailscale.exe' }
    if ($DryRun) {
        Write-Host "[..] Tailscale: sẽ tắt HTTPS (tailscale serve --https=443 off)" -ForegroundColor Yellow
    } else {
        & $ts serve --https=443 off *> $null
        Write-Host "[OK] Tailscale: đã tắt HTTPS. Bật lại xem bước 5 trong huong-dan-start-server.md" -ForegroundColor Green
    }
} else {
    Write-Host "[--] Tailscale serve: giữ nguyên cấu hình (thêm -Tailscale để tắt)" -ForegroundColor DarkGray
}

if ($DryRun) { Write-Host "`nChế độ xem trước (-DryRun): chưa tắt gì." -ForegroundColor Yellow }

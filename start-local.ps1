# =============================================================
# 「智巡电务」本机一键启动脚本（Windows / 非 Docker）
#   前提：本机已运行 MySQL(3306)，且已导入 sql/schema.sql
#   用法（在项目根目录执行）：
#       .\start-local.ps1 -MysqlPassword 你的密码
#   说明：defect-model（自研 YOLOv8 缺陷检测推理服务）首次使用前需
#       cd defect-model && pip install -r requirements.txt
#       python scripts/train.py   （weights/best.pt 已随包提供时可跳过）
# =============================================================
param(
    [Parameter(Mandatory = $false)][string]$MysqlPassword = $env:MYSQL_PASSWORD,
    [string]$MysqlUser = "root",
    [string]$MysqlHost = "127.0.0.1",
    [string]$MysqlPort = "3306",
    [string]$MysqlDb   = "power_insight"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Write-Host "项目目录: $root" -ForegroundColor Cyan

if (-not $MysqlPassword) {
    Write-Host "[提示] 未提供 MySQL 密码。可传入 -MysqlPassword，或先设置环境变量 MYSQL_PASSWORD。" -ForegroundColor Yellow
}

# 分别在新窗口启动四个服务，互不影响；ai-service 通过 .env 感知 defect-model
Write-Host "[1/4] 启动缺陷检测推理服务 (8501) ..." -ForegroundColor Green
Start-Process powershell -ArgumentList @(
    "-NoExit", "-Command",
    "cd '$root\defect-model'; python app\service.py"
)

Write-Host "[2/4] 启动 AI 微服务 (8000) ..." -ForegroundColor Green
Start-Process powershell -ArgumentList @(
    "-NoExit", "-Command",
    "cd '$root\ai-service'; python -m uvicorn main:app --host 127.0.0.1 --port 8000"
)

Write-Host "[3/4] 启动 Java 后端 (8080) ..." -ForegroundColor Green
Start-Process powershell -ArgumentList @(
    "-NoExit", "-Command",
    "cd '$root\backend'; `$env:MYSQL_HOST='$MysqlHost'; `$env:MYSQL_PORT='$MysqlPort'; `$env:MYSQL_DB='$MysqlDb'; `$env:MYSQL_USER='$MysqlUser'; `$env:MYSQL_PASSWORD='$MysqlPassword'; mvn spring-boot:run"
)

Write-Host "[4/4] 启动前端 (5173) ..." -ForegroundColor Green
Start-Process powershell -ArgumentList @(
    "-NoExit", "-Command",
    "cd '$root\frontend'; npm run dev"
)

Write-Host ""
Write-Host "已启动。约 40 秒后访问：" -ForegroundColor Cyan
Write-Host "  前端        http://localhost:5173/"
Write-Host "  后端健康    http://127.0.0.1:8080/api/dashboard/health"
Write-Host "  AI 健康     http://127.0.0.1:8000/v1/health"
Write-Host "  检测服务    http://127.0.0.1:8501/health"
Write-Host ""
Write-Host "首次使用请先导入数据库：" -ForegroundColor Yellow
Write-Host '  cmd /c "\"D:\XSW software\mysql\mysql-8.4.7-winx64\bin\mysql.exe\" -uroot -p<密码> < sql\schema.sql"'

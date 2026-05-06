# Проверка: в статике UI не должно остаться вызовов window.alert / window.confirm.
# Запуск из корня репозитория:  powershell -File tools/check-no-native-dialogs.ps1
$ErrorActionPreference = 'Stop'
$static = Join-Path $PSScriptRoot '..' 'docker' 'ui' 'static' | Resolve-Path
$fail = $false

function Test-FileContent {
  param([string]$Path, [string]$Pattern, [string]$Label)
  $raw = Get-Content -LiteralPath $Path -Raw -Encoding UTF8
  if ($raw -match $Pattern) {
    Write-Host "ОШИБКА: $Label — $Path" -ForegroundColor Red
    return $true
  }
  return $false
}

Get-ChildItem -LiteralPath $static -Filter '*.js' -File | ForEach-Object {
  $p = $_.FullName
  $base = $_.Name
  if ($base -eq 'confirm.js') {
    if (Test-FileContent $p 'window\.(alert|confirm)\s*\(' 'window.alert / window.confirm') { $fail = $true }
    continue
  }
  if (Test-FileContent $p '(?<![.$\w])alert\s*\(' 'вызов alert(') { $fail = $true }
  if (Test-FileContent $p 'window\.(alert|confirm)\s*\(' 'window.alert / window.confirm') { $fail = $true }
  if (Test-FileContent $p '(?<![.$\w])confirm\s*\(' 'вызов confirm(') { $fail = $true }
}

$html = Join-Path $static 'index.html'
if (Test-FileContent $html '(?<![.$\w])alert\s*\(' 'вызов alert(') { $fail = $true }
if (Test-FileContent $html 'window\.(alert|confirm)\s*\(' 'window.alert / window.confirm') { $fail = $true }
if (Test-FileContent $html '(?<![.$\w])confirm\s*\(' 'вызов confirm(') { $fail = $true }

if ($fail) {
  Write-Host 'Используйте appToast / appNotifyAlert и appConfirmAsk (см. app.js, notify.js, confirm.js).' -ForegroundColor Yellow
  exit 1
}
Write-Host 'OK: нативные alert/confirm в docker/ui/static не найдены.' -ForegroundColor Green
exit 0

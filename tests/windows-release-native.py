import os,subprocess
assert os.environ['GITHUB_REPOSITORY']=='toxi-dev/Cyphra'
ps=r"""
$ErrorActionPreference='Stop'
$root=Join-Path $env:RUNNER_TEMP 'Cyphra083Normal'
New-Item $root -ItemType Directory | Out-Null
$f=Join-Path $root 'candidate.exe'
gh api -H 'Accept: application/octet-stream' 'repos/toxi-dev/Cyphra/releases/assets/906045099' > $f
if ($LASTEXITCODE -ne 0){throw 'Draft installer inaccessible to existing CI read token'}
if ((Get-FileHash $f -Algorithm SHA256).Hash -ne 'bada34f8610985e2ee09d70c4a4eeeca3d839d95e51fb8dd2c799012eed3bafa'){throw 'Exact installer hash mismatch'}
$dst=Join-Path $root 'installed'
$i=Start-Process $f -ArgumentList @('/S',('/D='+$dst)) -Wait -PassThru
if($i.ExitCode -ne 0){throw 'NSIS failed'}
$m=Get-Content (Join-Path $dst 'cyphra.json') -Raw | ConvertFrom-Json
if($m.version -ne '0.8.3' -or $m.edition -ne 'public'){throw 'Wrong edition or version'}
Start-Process (Join-Path $dst 'Cyphra.exe') -ArgumentList '--personal'
$t=(Get-Date).AddSeconds(70)
do{Start-Sleep 2;$w=@(Get-Process librewolf -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 -and $_.Path -eq (Join-Path $dst 'runtime\librewolf.exe') })}until($w.Count -or (Get-Date) -ge $t)
if(!$w.Count){throw 'Native browser window did not appear'}
Write-Output 'CYPHRA_083_EXACT_WINDOWS_INSTALL_AND_NATIVE_LAUNCH_PASSED public'
$w | Stop-Process
"""
raise SystemExit(subprocess.run(['pwsh','-NoProfile','-NonInteractive','-Command',ps],check=False).returncode)

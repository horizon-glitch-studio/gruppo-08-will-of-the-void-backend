<#
Runs ONE k6 load test and collects the host-side data (CPU samples, limits, commit, backend log counts).
It clears and sets every environment variable explicitly, so nothing is inherited from the terminal.

Resource profiles (constants below, from the Render compute plans) limit the backend container:
  none            do not touch the container (default); the limits currently in force are only recorded
  unlimited       remove the limits
  render-free     0.1 CPU / 512 MB   (Render free web service)
  render-starter  0.5 CPU / 512 MB
  render-standard 1 CPU   / 2 GB
-PostgresProfile limits the LOCAL Postgres container (the production database is Neon, whose free plan
autoscales between 0.25 CU = 0.25 vCPU / 1 GB and 2 CU = 2 vCPU / 8 GB):
  none        do not touch it (default)
  unlimited   remove the limits
  neon-min    0.25 CPU / 1 GB   (smallest Neon compute, before it autoscales)
  neon-max    2 CPU             (largest Neon free compute; no memory limit, the Docker VM has less than 8 GB)
Limits are applied with `docker update` and the container is RESTARTED, because the JVM reads the
CPU/memory limits (heap size, GC choice, thread counts) only when it starts.

Examples (from the load-tests folder):
  .\run-k6.ps1 -Scenario realistic -Pool 5 -Levels 30 -Plateau 30 -Defense 0 -Label check
  .\run-k6.ps1 -Scenario realistic -Levels 100 -Plateau 180 -Defense 1 -Abort 0 -Label L100-r1
  .\run-k6.ps1 -Profile render-free -RateUnit 10 -Levels 2,4,6,8,10,12 -Plateau 180 -Defense 1 -Abort 0 -Label free-r1

Output: results\<UTC date>-<scenario>[-<label>]\  (summary.csv, endpoints.csv, run.txt, raw-summary.json from k6;
        cpu.csv, meta.txt, events.txt from this script). Use a different -Label for every run.
#>
param(
    [ValidateSet('realistic', 'register')][string]$Scenario = 'realistic',
    [string]$Levels = '',
    [int]$Plateau = 30,
    [int]$Pool = 300,
    [double]$RateScale = 1,
    [double]$RateUnit = 1,
    [ValidateSet(0, 1)][int]$Defense = 0,
    [ValidateSet(0, 1)][int]$Abort = 1,
    [string]$Label = '',
    [ValidateSet('none', 'unlimited', 'render-free', 'render-starter', 'render-standard')][string]$Profile = 'none',
    [ValidateSet('none', 'unlimited', 'neon-min', 'neon-max')][string]$PostgresProfile = 'none',
    [string]$SetupTimeout = '300s',
    [string]$BaseUrl = 'http://host.docker.internal:8080',
    [string]$HostUrl = 'http://localhost:8080',
    [string]$BackendContainer = 'wotv_backend',
    [string]$PostgresContainer = 'wotv_postgres',
    [int]$StartupTimeoutSeconds = 600,
    [int]$CpuIntervalSeconds = 5,
    [switch]$Compare,
    [switch]$Suite
)

$ErrorActionPreference = 'Stop'
$inv = [System.Globalization.CultureInfo]::InvariantCulture
if ($Levels -ne '') {
    $Levels = (($Levels -split '[,\s]+' | Where-Object { $_ -ne '' }) -join ',')
}

# Resource constants (Render compute plans). Cpus = 0 / MemoryMb = 0 means no limit.
$Profiles = @{
    'unlimited'       = @{ Cpus = 0.0; MemoryMb = 0 }
    'render-free'     = @{ Cpus = 0.1; MemoryMb = 512 }
    'render-starter'  = @{ Cpus = 0.5; MemoryMb = 512 }
    'render-standard' = @{ Cpus = 1.0; MemoryMb = 2048 }
}
# Neon free plan: autoscaling between 0.25 CU (0.25 vCPU, 1 GB) and 2 CU (2 vCPU, 8 GB).
$PostgresProfiles = @{
    'unlimited' = @{ Cpus = 0.0; MemoryMb = 0 }
    'neon-min'  = @{ Cpus = 0.25; MemoryMb = 1024 }
    'neon-max'  = @{ Cpus = 2.0; MemoryMb = 0 }
}

$root = Split-Path -Parent $MyInvocation.MyCommand.Path
$compareMode = [bool]$Compare

function Extract-CompareValue {
    param([string]$Text, [string]$Pattern, [string]$Fallback = $null)
    if ($null -eq $Text) { return $Fallback }
    $m = [regex]::Match($Text, $Pattern)
    if ($m.Success) { return $m.Groups[1].Value }
    return $Fallback
}

$day = (Get-Date).ToUniversalTime().ToString('yyyy-MM-dd')
$runDir = "$day-$Scenario"
if ($Label -ne '') { $runDir = "$runDir-$Label" }
$runPath = Join-Path $root "results\$runDir"
if (Test-Path (Join-Path $runPath 'summary.csv')) {
    throw "Results already exist in $runPath. Use a different -Label."
}
if (-not $compareMode) {
    # k6 does not create the folder, so it has to exist before the run.
    New-Item -ItemType Directory -Force -Path $runPath | Out-Null
}

function Set-ContainerLimits {
    param([string]$Name, [double]$Cpus, [int]$MemoryMb)
    $current = (docker inspect -f '{{.HostConfig.NanoCpus}} {{.HostConfig.Memory}}' $Name).Trim().Split(' ')
    if ($LASTEXITCODE -ne 0) { throw "docker inspect failed for $Name" }
    $currentCpus = [double]::Parse($current[0], $inv)
    $currentMemory = [double]::Parse($current[1], $inv)
    $clearCpu = $Cpus -eq 0 -and $currentCpus -gt 0
    $clearMemory = $MemoryMb -eq 0 -and $currentMemory -gt 0
    if ($clearCpu -or $clearMemory) {
        if ($Name -eq $BackendContainer) { $service = 'backend' }
        elseif ($Name -eq $PostgresContainer) { $service = 'postgresdb' }
        else { throw "Cannot recreate unsupported container $Name to clear its limits" }
        $composeFile = Join-Path (Split-Path -Parent $root) 'compose.yaml'
        docker compose -f $composeFile --profile app up -d --no-build --force-recreate --no-deps $service | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "Could not recreate $service to clear its resource limits" }
    }
    if ($Cpus -eq 0 -and $MemoryMb -eq 0) { return }

    $dockerArgs = @('update')
    if ($Cpus -gt 0) { $dockerArgs += @('--cpus', $Cpus.ToString($inv)) }
    if ($MemoryMb -gt 0) { $dockerArgs += @('--memory', "$($MemoryMb)m", '--memory-swap', "$($MemoryMb)m") }
    $running = (docker inspect -f '{{.State.Running}}' $Name).Trim()
    if ($LASTEXITCODE -ne 0) { throw "docker inspect failed for $Name" }
    if ($running -eq 'true') {
        docker stop --time 30 $Name | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "docker stop failed for $Name" }
    }
    try {
        & docker @dockerArgs $Name | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "docker update failed for $Name (recreate it from its compose file to clear the limits)" }
    }
    finally {
        docker start $Name | Out-Null
        if ($LASTEXITCODE -ne 0) { throw "docker start failed for $Name" }
    }
}

function Get-ContainerLimits {
    param([string]$Name)
    try {
        $raw = (docker inspect -f '{{.HostConfig.NanoCpus}} {{.HostConfig.Memory}}' $Name).Trim().Split(' ')
        $cpus = [double]::Parse($raw[0], $inv) / 1e9
        $mem = [math]::Round([double]::Parse($raw[1], $inv) / 1MB)
        return "cpus=$($cpus.ToString('0.##', $inv)) memory_mb=$mem (0 = no limit)"
    }
    catch { return 'unknown' }
}

function Wait-Backend {
    $deadline = (Get-Date).AddSeconds($StartupTimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        try {
            Invoke-WebRequest -Uri "$HostUrl/api/v1/auth/login" -Method Post -Body '{}' -ContentType 'application/json' -UseBasicParsing -TimeoutSec 5 | Out-Null
            return
        }
        catch {
            if ($_.Exception.Response) { return } # any HTTP answer (e.g. 400) means the server is up
        }
        Start-Sleep -Seconds 3
    }
    throw "Backend did not answer on $HostUrl within $StartupTimeoutSeconds s"
}

# Apply the resource profiles (Postgres first: the backend needs it when it starts).
if ($PostgresProfile -ne 'none') {
    $pg = $PostgresProfiles[$PostgresProfile]
    Write-Host "Setting $PostgresContainer limits ($PostgresProfile): cpus=$($pg.Cpus) memory_mb=$($pg.MemoryMb)"
    Set-ContainerLimits -Name $PostgresContainer -Cpus $pg.Cpus -MemoryMb $pg.MemoryMb
}
if ($Profile -ne 'none') {
    $limits = $Profiles[$Profile]
    Write-Host "Setting $BackendContainer limits ($Profile): cpus=$($limits.Cpus) memory_mb=$($limits.MemoryMb)"
    Set-ContainerLimits -Name $BackendContainer -Cpus $limits.Cpus -MemoryMb $limits.MemoryMb
}
if ($Profile -ne 'none' -or $PostgresProfile -ne 'none') {
    Write-Host "Waiting for the backend (up to $StartupTimeoutSeconds s; with 0.1 CPU the start takes minutes)..."
    Wait-Backend
    if ($Profile -eq 'render-free' -and $Levels -eq '') {
        Write-Warning 'The default levels are meant for an unlimited backend: with 0.1 CPU everything will fail. Try -RateUnit 10 -Levels 2,4,6,8,10,12.'
    }
}

# Clear every variable the compose file reads, then set them all explicitly.
$names = 'BASE_URL', 'SCENARIO', 'POOL', 'RATE_SCALE', 'RATE_UNIT', 'SETUP_TIMEOUT', 'LEVELS', 'PLATEAU', 'DEFENSE', 'ABORT', 'RUN_LABEL', 'RUN_DIR'
function Clear-K6Env { foreach ($n in $names) { Remove-Item -Path "Env:$n" -ErrorAction SilentlyContinue } }
Clear-K6Env
$env:BASE_URL = $BaseUrl
$env:SCENARIO = $Scenario
$env:POOL = "$Pool"
$env:RATE_SCALE = $RateScale.ToString($inv)
$env:RATE_UNIT = $RateUnit.ToString($inv)
$env:SETUP_TIMEOUT = $SetupTimeout
$env:LEVELS = $Levels
$env:PLATEAU = "$Plateau"
$env:DEFENSE = "$Defense"
$env:ABORT = "$Abort"
$env:RUN_LABEL = $Label
$env:RUN_DIR = $runDir

if (-not $compareMode) {
    # Metadata (limits are read back from Docker, so they are the ones really in force)
    $startUtc = (Get-Date).ToUniversalTime()
    $commit = 'unknown'; $dirty = 'unknown'; $ncpu = 'unknown'
    try { $commit = (git -C $root rev-parse --short HEAD).Trim(); $dirty = if ((git -C $root status --porcelain)) { 'yes' } else { 'no' } } catch { }
    try { $ncpu = (docker info --format '{{.NCPU}}').Trim() } catch { }
    @(
        "start_utc=$($startUtc.ToString('o'))",
        "commit=$commit",
        "working_tree_dirty=$dirty",
        "docker_ncpu=$ncpu",
        "profile=$Profile postgres_profile=$PostgresProfile base_url=$BaseUrl",
        "backend_limits=$(Get-ContainerLimits $BackendContainer)",
        "postgres_limits=$(Get-ContainerLimits $PostgresContainer)",
        "scenario=$Scenario levels=$Levels plateau=$Plateau pool=$Pool rate_scale=$($env:RATE_SCALE) rate_unit=$($env:RATE_UNIT) defense=$Defense abort=$Abort label=$Label",
        'note: the JVM options of the backend (-Xmx, MaxRAMPercentage) are not read here, write them by hand if they matter.'
    ) | Set-Content -Path (Join-Path $runPath 'meta.txt') -Encoding utf8
}

if (-not $compareMode) {
    # CPU / memory samples of every running container, UTC timestamps (same clock as run.txt).
    $cpuFile = Join-Path $runPath 'cpu.csv'
    'timestamp_utc,container,cpu_pct,mem_usage' | Set-Content -Path $cpuFile -Encoding ascii
    $job = $null
    $job = Start-Job -ArgumentList $cpuFile, $CpuIntervalSeconds -ScriptBlock {
        param($file, $every)
        while ($true) {
            $t0 = Get-Date
            $lines = docker stats --no-stream --format '{{.Name}},{{.CPUPerc}},{{.MemUsage}}'
            $ts = (Get-Date).ToUniversalTime().ToString('o') # timestamp AFTER the measurement
            foreach ($l in $lines) { Add-Content -Path $file -Value "$ts,$l" }
            $wait = $every - ((Get-Date) - $t0).TotalSeconds
            if ($wait -gt 0) { Start-Sleep -Seconds $wait }
        }
    }
}

$k6Exit = 1
Push-Location $root
try {
    if (-not $compareMode) {
        docker compose -f docker-compose.k6.yml up --build --exit-code-from k6
        $k6Exit = $LASTEXITCODE
    }
}
finally {
    Pop-Location
    if ($job -ne $null) {
        Stop-Job $job -ErrorAction SilentlyContinue
        Remove-Job $job -Force -ErrorAction SilentlyContinue
    }
    Clear-K6Env
}

if (-not $compareMode) {
    # Backend log lines that mention the exception during the run (approximate: one exception can span several lines).
    $stale = 'n/a'
    $prevPreference = $ErrorActionPreference
    $ErrorActionPreference = 'Continue' # Windows PowerShell 5.1 turns native stderr into errors when 2>&1 is used
    try {
        $stale = @(docker logs $BackendContainer --since $startUtc.ToString('o') 2>&1 | Select-String -Pattern 'StaleObjectStateException').Count
    } catch { }
    $ErrorActionPreference = $prevPreference
    # With a memory limit, OOMKilled=true means the JVM was killed: the run is not valid.
    $oom = 'unknown'
    try { $oom = (docker inspect -f 'oom_killed={{.State.OOMKilled}} restarts={{.RestartCount}}' $BackendContainer).Trim() } catch { }
    @(
        "stale_object_state_exception_lines=$stale (whole run, container $BackendContainer)",
        "backend_state: $oom",
        "k6_exit_code=$k6Exit (99 = a threshold was crossed)"
    ) | Set-Content -Path (Join-Path $runPath 'events.txt') -Encoding utf8

    Write-Host "Done. Results in $runPath (k6 exit code $k6Exit)"
}

# ===========================================================================
# COMPARE REPORT
# ===========================================================================
function Write-CompareReport {
    $resultsRoot = Join-Path $root 'results'
    if (-not (Test-Path $resultsRoot)) {
        Write-Host "No results folder found at $resultsRoot."
        return
    }
    $folders = @(Get-ChildItem -Path $resultsRoot -Directory)
    if ($folders.Count -eq 0) {
        $md = "# Load Test Comparison Report`n`nGenerated: $(Get-Date -Format 'o') UTC`n`nNo run results found in `results/`. Run k6 tests first, then re-run with `-Compare`."
        $md | Set-Content -Path (Join-Path $resultsRoot 'COMPARE.md') -Encoding utf8
        Write-Host "Wrote $(Join-Path $resultsRoot 'COMPARE.md') (no results)."
        return
    }

    $rows = @()
    foreach ($folder in $folders) {
        $folderPath = $folder.FullName
        $folderName = $folder.Name
        $summaryPath = Join-Path $folderPath 'summary.csv'
        $runPath = Join-Path $folderPath 'run.txt'
        $cpuPath = Join-Path $folderPath 'cpu.csv'
        $metaPath = Join-Path $folderPath 'meta.txt'
        $eventsPath = Join-Path $folderPath 'events.txt'
        $summary = $null
        if (Test-Path $summaryPath) { $summary = Get-Content $summaryPath -Encoding utf8 }
        $runTxt = $null
        if (Test-Path $runPath) { $runTxt = Get-Content $runPath -Encoding utf8 -Raw }
        $cpuTxt = $null
        if (Test-Path $cpuPath) { $cpuTxt = Get-Content $cpuPath -Encoding ascii }
        $metaTxt = $null
        if (Test-Path $metaPath) { $metaTxt = Get-Content $metaPath -Encoding utf8 -Raw }
        $eventsTxt = $null
        if (Test-Path $eventsPath) { $eventsTxt = Get-Content $eventsPath -Encoding utf8 -Raw }
        $scenarioFallback = 'unknown'
        if ($folderName -match '-(\w+)-') { $scenarioFallback = $Matches[1] }
        $scenario = Extract-CompareValue -Text $runTxt -Pattern 'scenario=(\S+)' -Fallback $scenarioFallback
        $backendProfile = Extract-CompareValue -Text $metaTxt -Pattern 'profile=(\S+)'
        $postgresProfile = Extract-CompareValue -Text $metaTxt -Pattern 'postgres_profile=(\S+)'
        $label = Extract-CompareValue -Text $runTxt -Pattern 'label=(\S+)'
        if ($null -eq $label -or $label -eq '-') { $label = '' }
        $abort = Extract-CompareValue -Text $runTxt -Pattern 'abort=(\d+)'

        $summaryRows = @()
        if ($summary) {
            $lines = $summary | Where-Object { $_.Trim() -ne '' }
            if ($lines.Count -gt 1) {
                $header = $lines[0].Split(',')
                for ($i = 1; $i -lt $lines.Count; $i++) {
                    $vals = $lines[$i].Split(',')
                    $row = @{}
                    for ($j = 0; $j -lt [Math]::Min($header.Count, $vals.Count); $j++) {
                        $row[$header[$j].Trim()] = $vals[$j].Trim()
                    }
                    $summaryRows += $row
                }
            }
        }

        $sustainedRows = @($summaryRows | Where-Object { $_.sustained -eq 'yes' })
        $lastSustained = $null
        $p95AtSustained = $null
        $errPctAtSustained = $null
        $reqSAtSustained = $null
        if ($sustainedRows.Count -gt 0) {
            $lastSustained = $sustainedRows[-1].level_target_iter_s
            $p95AtSustained = $sustainedRows[-1].p95_ms
            $errPctAtSustained = $sustainedRows[-1].error_pct
            $reqSAtSustained = $sustainedRows[-1].req_s
        }

        $firstViolated = Extract-CompareValue -Text $runTxt -Pattern 'first level violating the criteria \(iter/s\): (\S+)'
        $levelsWithoutData = Extract-CompareValue -Text $runTxt -Pattern 'levels without plateau data \(run aborted, or setup failed\): (.+)'

        $oomKilled = $false
        if ($eventsTxt -match 'oom_killed=true') { $oomKilled = $true }
        $k6Exit = Extract-CompareValue -Text $eventsTxt -Pattern 'k6_exit_code=(\d+)'
        $abortFlag = $false
        if ($abort -eq '1') { $abortFlag = $true }

        $validityIssues = @()
        if (-not (Test-Path $eventsPath)) { $validityIssues += 'MISSING_EVENTS' }
        if ($oomKilled) { $validityIssues += 'OOM_KILLED' }
        if ($abortFlag -and $k6Exit -eq '99') { $validityIssues += 'ABORT=1 (last level partial)' }
        if ($levelsWithoutData -and $levelsWithoutData -ne 'none') { $validityIssues += 'MISSING_LEVELS' }
        if ($k6Exit -eq '99') { $validityIssues += 'THRESHOLD_CROSSED' }
        $validity = if ($validityIssues.Count -eq 0) { 'valid' } else { $validityIssues -join ', ' }

        $cpuCost = $null
        if ($lastSustained -and $reqSAtSustained -and $reqSAtSustained -ne '' -and $cpuTxt) {
            $sustRow = $sustainedRows[-1]
            $startUtc = $sustRow.plateau_start_utc
            $endUtc = $sustRow.plateau_end_utc
            if ($startUtc -and $endUtc) {
                $startDt = [DateTime]::Parse($startUtc, $inv)
                $endDt = [DateTime]::Parse($endUtc, $inv)
                $cpuSamples = @()
                foreach ($line in $cpuTxt) {
                    if ($line -match '^timestamp_utc,') { continue }
                    $parts = $line.Split(',')
                    if ($parts.Count -lt 3) { continue }
                    if ($parts[1] -ne $BackendContainer) { continue }
                    try {
                        $ts = [DateTime]::Parse($parts[0], $inv)
                        if ($ts -ge $startDt -and $ts -le $endDt) {
                            $cpuSamples += [double]::Parse($parts[2].TrimEnd('%'), $inv)
                        }
                    } catch { }
                }
                if ($cpuSamples.Count -gt 0) {
                    $avgCpuPct = ($cpuSamples | Measure-Object -Average).Average
                    $reqSDbl = [double]$reqSAtSustained
                    if ($reqSDbl -gt 0) { $cpuCost = ($avgCpuPct / 100) / $reqSDbl }
                }
            }
        }

        $rows += [pscustomobject]@{
            Scenario         = $scenario
            BackendProfile   = $backendProfile
            PostgresProfile  = $postgresProfile
            Label            = $label
            LastSustained    = $lastSustained
            FirstViolated    = $firstViolated
            P95AtSustained   = $p95AtSustained
            ErrorPctAtSust   = $errPctAtSustained
            ReqSAtSustained  = $reqSAtSustained
            CpuCostPerOp     = $cpuCost
            Validity         = $validity
        }
    }

    $lines = @()
    $lines += '# Load Test Comparison Report'
    $lines += ''
    $lines += "Generated: $(Get-Date -Format 'o') UTC"
    $lines += ''
    $lines += '| Scenario | Backend profile | Postgres profile | Label | Last sustained (iter/s) | First violated (iter/s) | p95 @ sustained (ms) | Error % @ sustained | Req/s @ sustained | CPU cost / op | Validity |'
    $lines += '|---|---|---|---|---|---|---|---|---|---|---|'
    foreach ($r in $rows) {
        $lines += "| $($r.Scenario) | $($r.BackendProfile) | $($r.PostgresProfile) | $($r.Label) | $($r.LastSustained) | $($r.FirstViolated) | $($r.P95AtSustained) | $($r.ErrorPctAtSust) | $($r.ReqSAtSustained) | $($r.CpuCostPerOp) | $($r.Validity) |"
    }
    $lines += ''
    $lines += '## Notes'
    $lines += '- `Last sustained` = last level where errors < 1%, p95 < 2000 ms, started iterations >= 97% of target.'
    $lines += '- `First violated` = first level that breaks one of the criteria (the breakpoint).'
    $lines += '- `CPU cost / op` = average backend CPU (cores) during the plateau divided by req/s.'
    $lines += '- Validity flags: `OOM_KILLED` = backend killed by memory limit; `ABORT=1` = last level partial; `MISSING_LEVELS` = some levels have no plateau data; `MISSING_EVENTS` = host-side completion/health metadata is absent; `THRESHOLD_CROSSED` = k6 exited 99 (abort threshold crossed).'
    $lines += '- A run is comparable only when marked `valid`.'
    $lines += ''

    $md = $lines -join "`n"
    $outPath = Join-Path $resultsRoot 'COMPARE.md'
    $md | Set-Content -Path $outPath -Encoding utf8
    Write-Host "Wrote $outPath ($($rows.Count) run(s))."
}

function Extract-CompareValue {
    param([string]$Text, [string]$Pattern, [string]$Fallback = $null)
    if ($null -eq $Text) { return $Fallback }
    $m = [regex]::Match($Text, $Pattern)
    if ($m.Success) { return $m.Groups[1].Value }
    return $Fallback
}

# ===========================================================================
# SUITE REPORT - predefined runbook sequence
# ===========================================================================
function Write-SuiteReport {
    $scriptPath = $PSCommandPath

    $suite = @(
        @{ Scenario = 'realistic'; Pool = 5;   Levels = '30';       Plateau = 30;  Defense = 0; Abort = 1; Label = 'sanity-r1';    Profile = 'none'      },
        @{ Scenario = 'realistic'; Pool = 300; Levels = '40,60,80,100,120'; Plateau = 60;  Defense = 0; Abort = 0; Label = 'sweep-r1';   Profile = 'none'      },
        @{ Scenario = 'realistic'; Pool = 300; Levels = '2,4,6,8,10,12';   Plateau = 180; Defense = 1; Abort = 0; Label = 'free-r1';     Profile = 'render-free' },
        @{ Scenario = 'realistic'; Pool = 300; Levels = '10,20,30,40,50';  Plateau = 180; Defense = 1; Abort = 0; Label = 'starter-r1'; Profile = 'render-starter' },
        @{ Scenario = 'realistic'; Pool = 300; Levels = '20,40,60,80,100'; Plateau = 180; Defense = 1; Abort = 0; Label = 'standard-r1'; Profile = 'render-standard' },
        @{ Scenario = 'register';  Pool = 0;   Levels = '2,5,10,20,40';    Plateau = 60;  Defense = 0; Abort = 0; Label = 'register-r1'; Profile = 'none'      }
    )

    Write-Host ""
    Write-Host "=== Load test suite: $($suite.Count) runs ==="
    Write-Host "The following commands will be executed:"
    foreach ($entry in $suite) {
        $cmdArgs = @(
            "-Scenario", $entry.Scenario,
            "-Pool", $entry.Pool,
            "-Levels", $entry.Levels,
            "-Plateau", $entry.Plateau,
            "-Defense", $entry.Defense,
            "-Abort", $entry.Abort,
            "-Label", $entry.Label,
            "-Profile", $entry.Profile
        )
        Write-Host ("  .\run-k6.ps1 " + ($cmdArgs -join ' '))
    }
    Write-Host ""

    $failed = @()
    foreach ($entry in $suite) {
        $label = $entry.Label
        $cmdStr = "& `'$scriptPath`' -Scenario $($entry.Scenario) -Pool $($entry.Pool) -Levels `'$($entry.Levels)`' -Plateau $($entry.Plateau) -Defense $($entry.Defense) -Abort $($entry.Abort) -Label `'$label`' -Profile `'$($entry.Profile)`'"
        Write-Host ""
        Write-Host "--- Run: $label ---"
        Write-Host $cmdStr
        try {
            Invoke-Expression $cmdStr
            if ($LASTEXITCODE -ne 0) {
                Write-Warning "Run '$label' exited with code $LASTEXITCODE."
                $failed += $label
            } else {
                Write-Host "Run '$label' completed."
            }
        }
        catch {
            Write-Warning "Run '$label' failed: $_"
            $failed += $label
        }
    }

    Write-Host ""
    Write-Host "=== Suite complete ==="
    if ($failed.Count -gt 0) {
        Write-Warning "Failed runs: $($failed -join ', ')"
    }
    else {
        Write-Host "All runs completed."
    }

    Write-CompareReport
}

if ($Compare) {
    Write-CompareReport
    exit
}
elseif ($Suite) {
    Write-SuiteReport
    exit
}
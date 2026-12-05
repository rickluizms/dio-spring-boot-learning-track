param(
    [ValidateSet('run', 'test', 'evaluate', 'package')]
    [string]$Action = 'run',
    [string]$JdkHome = 'D:\Tools\java\jdk-25.0.5.1+2'
)
$ErrorActionPreference = 'Stop'
if (-not (Test-Path -LiteralPath (Join-Path $JdkHome 'bin\java.exe'))) {
    throw 'JDK não encontrado. Informe -JdkHome com um JDK 25.'
}
$env:JAVA_HOME = $JdkHome
$env:GRADLE_USER_HOME = 'D:\Tools\gradle-cache'
$envFile = Join-Path $PSScriptRoot '.env'
if (Test-Path -LiteralPath $envFile) {
    foreach ($line in Get-Content -LiteralPath $envFile -Encoding utf8) {
        if ($line -match '^\s*OPENAI_API_KEY\s*=\s*(.*?)\s*$') {
            $value = $Matches[1]
            if ($value.Length -ge 2 -and (($value[0] -eq [char]34 -and $value[-1] -eq [char]34) -or
                    ($value[0] -eq [char]39 -and $value[-1] -eq [char]39))) {
                $value = $value.Substring(1, $value.Length - 2)
            }
            if (-not [string]::IsNullOrWhiteSpace($value)) { $env:OPENAI_API_KEY = $value }
        }
    }
}
$task = switch ($Action) {
    'run' { 'bootRun' }
    'test' { 'test' }
    'evaluate' { 'aiEvaluation' }
    'package' { 'bootJar' }
}
Push-Location $PSScriptRoot
try {
    & .\gradlew.bat $task --console=plain --no-daemon
    if ($LASTEXITCODE -ne 0) { throw "Gradle terminou com código $LASTEXITCODE." }
} finally {
    Pop-Location
}

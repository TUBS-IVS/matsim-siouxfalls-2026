# Recover the pinned 2014 scenario files from MATSim and verify local copies.
$ErrorActionPreference = 'Stop'
$ref = '2026.0'
$base = "https://raw.githubusercontent.com/matsim-org/matsim-libs/$ref/examples/scenarios/siouxfalls-2014"
$target = Join-Path $PSScriptRoot '../scenarios/siouxfalls-2014'

foreach ($entry in Get-Content -LiteralPath (Join-Path $target 'SHA256SUMS')) {
    $expected, $file = $entry -split '\s+', 2
    $destination = Join-Path $target $file
    if (Test-Path -LiteralPath $destination -PathType Leaf) {
        $actual = (Get-FileHash -LiteralPath $destination -Algorithm SHA256).Hash
        if ($actual -ne $expected) {
            throw "SHA-256 mismatch for $destination (expected $expected, got $actual)."
        }
    } else {
        $partial = "$destination.$([guid]::NewGuid()).partial"
        try {
            Write-Output "Downloading $file"
            Invoke-WebRequest -UseBasicParsing -Uri "$base/$file" -OutFile $partial
            $actual = (Get-FileHash -LiteralPath $partial -Algorithm SHA256).Hash
            if ($actual -ne $expected) {
                throw "SHA-256 mismatch for $file (expected $expected, got $actual)."
            }
            Move-Item -LiteralPath $partial -Destination $destination
        } finally {
            if (Test-Path -LiteralPath $partial) {
                Remove-Item -LiteralPath $partial
            }
        }
    }
    Write-Output "OK: $file matches SHA-256 $expected"
}

# Fetch the dated South Dakota extract and verify it against the committed SHA-256.
$ErrorActionPreference = 'Stop'
$scenario = Join-Path $PSScriptRoot '../scenarios/siouxfalls-2026'
$pin = Join-Path $scenario 'osm-extract.sha256'
$expected, $file = (Get-Content -LiteralPath $pin -Raw).Trim() -split '\s+', 2
$url = "https://download.geofabrik.de/north-america/us/$file"
$target = Join-Path $scenario 'osm'
$destination = Join-Path $target $file

function Confirm-ExtractHash($path) {
    $actual = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash
    if ($actual -ne $expected) {
        throw "SHA-256 mismatch for $file (expected $expected, got $actual)."
    }
}

if (Test-Path -LiteralPath $destination -PathType Leaf) {
    Confirm-ExtractHash $destination
} else {
    New-Item -ItemType Directory -Force -Path $target | Out-Null
    $partial = "$destination.$([guid]::NewGuid()).partial"
    try {
        Write-Output "Downloading $url"
        try {
            Invoke-WebRequest -UseBasicParsing -Uri $url -OutFile $partial
        } catch {
            throw "Download failed for $url. If the dated extract has expired, place a verified archive copy at $destination. $_"
        }
        Confirm-ExtractHash $partial
        Move-Item -LiteralPath $partial -Destination $destination
    } finally {
        if (Test-Path -LiteralPath $partial) {
            Remove-Item -LiteralPath $partial
        }
    }
}
Write-Output "OK: $file matches SHA-256 $expected"

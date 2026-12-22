param([string]$ModelDirectory = (Join-Path $PSScriptRoot '../models/face'))
$ErrorActionPreference = 'Stop'
$commit = '48b10fa505aeb51fbd127fc60a5c660040e823b7'
$models = @(
    @{ Folder='face_detection_yunet'; File='face_detection_yunet_2023mar.onnx'; Local='face-detection.onnx'; Size=232589; Hash='8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4' },
    @{ Folder='face_recognition_sface'; File='face_recognition_sface_2021dec.onnx'; Local='face-embedding.onnx'; Size=38696353; Hash='0ba9fbfa01b5270c96627c4ef784da859931e02f04419c829e83484087c34e79' }
)
$destination = [IO.Path]::GetFullPath($ModelDirectory)
New-Item -ItemType Directory -Force -Path $destination | Out-Null
foreach ($model in $models) {
    $target = Join-Path $destination $model.Local
    $source = "https://media.githubusercontent.com/media/opencv/opencv_zoo/$commit/models/$($model.Folder)/$($model.File)"
    if (Test-Path -LiteralPath $target) {
        if ((Get-Item -LiteralPath $target).Length -ne $model.Size -or
            (Get-FileHash -LiteralPath $target -Algorithm SHA256).Hash.ToLowerInvariant() -ne $model.Hash) {
            throw "Existing model checksum mismatch: $($model.Local). Move it aside explicitly before installing."
        }
    } else {
        $temporary = Join-Path $destination ([guid]::NewGuid().ToString() + '.download')
        try {
            & curl.exe --fail --location --proto '=https' --tlsv1.2 --max-time 180 $source --output $temporary
            if ($LASTEXITCODE -ne 0) { throw 'Official model download failed.' }
            if ((Get-Item -LiteralPath $temporary).Length -ne $model.Size -or
                (Get-FileHash -LiteralPath $temporary -Algorithm SHA256).Hash.ToLowerInvariant() -ne $model.Hash) {
                throw 'Downloaded model failed checksum/size validation.'
            }
            Move-Item -LiteralPath $temporary -Destination $target
        } finally {
            if (Test-Path -LiteralPath $temporary) { Remove-Item -LiteralPath $temporary }
        }
    }
    foreach ($notice in @('LICENSE', 'README.md')) {
        & curl.exe --fail --location --proto '=https' --max-time 60 "https://raw.githubusercontent.com/opencv/opencv_zoo/$commit/models/$($model.Folder)/$notice" --output (Join-Path $destination "$($model.Folder)-$notice")
        if ($LASTEXITCODE -ne 0) { throw 'Required model license/README download failed.' }
    }
    Write-Output "Validated $($model.Local) sha256=$($model.Hash)"
}
Write-Output 'Detection/embedding only. No approved PAD provider is installed; authentication remains unavailable.'

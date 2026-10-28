param([string]$ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path)
$ErrorActionPreference = 'Stop'
$documentNames = @('DE_CUONG_DU_AN_EDGE_AI_SQUAT', 'KE_HOACH_VA_PHAN_CONG_NHOM_3_NGUOI')
$wordApplication = $null
$ownedDocument = $null
$quitOwnedInstance = $false
try {
    $wordApplication = New-Object -ComObject Word.Application
    $quitOwnedInstance = ($wordApplication.Documents.Count -eq 0)
    if ($quitOwnedInstance) { $wordApplication.Visible = $false }
    $previousAlerts = $wordApplication.DisplayAlerts
    $wordApplication.DisplayAlerts = 0
    foreach ($documentName in $documentNames) {
        $inputPath = Join-Path $ProjectRoot ('docs\word\' + $documentName + '.docx')
        $renderPath = Join-Path $ProjectRoot ('.work\render-' + $documentName)
        New-Item -ItemType Directory -Path $renderPath -Force | Out-Null
        $pdfPath = Join-Path $renderPath ($documentName + '.pdf')
        $ownedDocument = $wordApplication.Documents.Open($inputPath, $false, $true, $false)
        $ownedDocument.Repaginate()
        $pageCount = $ownedDocument.ComputeStatistics(2)
        $ownedDocument.ExportAsFixedFormat($pdfPath, 17)
        Write-Output ($documentName + ': ' + $pageCount + ' pages')
        $ownedDocument.Close(0)
        [void][System.Runtime.InteropServices.Marshal]::FinalReleaseComObject($ownedDocument)
        $ownedDocument = $null
    }
} finally {
    if ($null -ne $ownedDocument) {
        $ownedDocument.Close(0)
        [void][System.Runtime.InteropServices.Marshal]::FinalReleaseComObject($ownedDocument)
    }
    if ($null -ne $wordApplication) {
        $wordApplication.DisplayAlerts = $previousAlerts
        if ($quitOwnedInstance) { $wordApplication.Quit() }
        [void][System.Runtime.InteropServices.Marshal]::FinalReleaseComObject($wordApplication)
    }
}

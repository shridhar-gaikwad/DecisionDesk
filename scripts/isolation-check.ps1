<#
.SYNOPSIS
  Tenant isolation checks against a running DecisionDesk backend (brief §11: "explicitly test isolation").
  A runnable script, not unit tests. Registers two fresh throwaway orgs each run, uploads one existing
  sample-data PDF to each, then runs 6 cross-org checks and prints PASS/FAIL. Exits non-zero if any fail.

.PARAMETER BaseUrl
  The backend's base URL. Default: http://localhost:8080

.EXAMPLE
  .\isolation-check.ps1
#>
param(
    [string]$BaseUrl = "http://localhost:8080"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$suffix = [guid]::NewGuid().ToString("N").Substring(0, 8)

$orgA = @{
    Name     = "IsolationCheck-A-$suffix"
    Email    = "isocheck-a-$suffix@test.sample"
    Password = "SampleData123!"
    Pdf      = Join-Path $root "sample-data\riverside-university\Scholarship_Rules.pdf"
}
$orgB = @{
    Name     = "IsolationCheck-B-$suffix"
    Email    = "isocheck-b-$suffix@test.sample"
    Password = "SampleData123!"
    Pdf      = Join-Path $root "sample-data\northwind-corp\Remote_Work_Policy.pdf"
}

$results = @()
function Record($name, $pass, $detail) {
    $script:results += [PSCustomObject]@{ Check = $name; Result = $(if ($pass) { "PASS" } else { "FAIL" }); Detail = $detail }
    $color = if ($pass) { "Green" } else { "Red" }
    Write-Host "[$($(if ($pass) { 'PASS' } else { 'FAIL' }))] $name - $detail" -ForegroundColor $color
}

function Register($org) {
    try {
        return Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/register" -ContentType 'application/json' `
            -Body (@{ organizationName = $org.Name; email = $org.Email; password = $org.Password } | ConvertTo-Json)
    } catch {
        Write-Host "Registration failed for $($org.Name): $($_.Exception.Message)"
        throw
    }
}

function Upload($jwt, $path) {
    Add-Type -AssemblyName System.Net.Http
    $client = New-Object System.Net.Http.HttpClient
    $client.DefaultRequestHeaders.Authorization = New-Object System.Net.Http.Headers.AuthenticationHeaderValue("Bearer", $jwt)
    $content = New-Object System.Net.Http.MultipartFormDataContent
    [byte[]]$bytes = [System.IO.File]::ReadAllBytes($path)
    $byteContent = New-Object System.Net.Http.ByteArrayContent(, $bytes)
    $byteContent.Headers.ContentType = [System.Net.Http.Headers.MediaTypeHeaderValue]::Parse("application/pdf")
    $content.Add($byteContent, "file", (Split-Path -Leaf $path))
    $resp = $client.PostAsync("$BaseUrl/api/documents", $content).GetAwaiter().GetResult()
    $body = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
    if (-not $resp.IsSuccessStatusCode) { throw "upload failed: $body" }
    return ($body | ConvertFrom-Json).document.id
}

function Wait-Ready($jwt, $documentId) {
    $deadline = (Get-Date).AddMinutes(2)
    while ((Get-Date) -lt $deadline) {
        $docs = Invoke-RestMethod -Uri "$BaseUrl/api/documents" -Headers @{ Authorization = "Bearer $jwt" }
        $doc = $docs.documents | Where-Object { $_.id -eq $documentId }
        if ($doc.status -eq "READY") { return }
        if ($doc.status -eq "FAILED") { throw "document processing failed: $($doc.errorCode)" }
        Start-Sleep -Seconds 2
    }
    throw "timed out waiting for document $documentId to become READY"
}

function Ask($token, $question) {
    return Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/ask" -ContentType 'application/json' `
        -Body (@{ assistantToken = $token; question = $question; includeTrace = $false } | ConvertTo-Json)
}

function Get-StatusCode($exception) {
    if ($exception.Exception.Response) { return [int]$exception.Exception.Response.StatusCode }
    return $null
}

function Get-ErrorCode($exception) {
    # PowerShell 5.1 does not populate $_.ErrorDetails.Message for application/problem+json; read the raw stream.
    try {
        $stream = $exception.Exception.Response.GetResponseStream()
        $reader = New-Object System.IO.StreamReader($stream)
        $body = $reader.ReadToEnd()
        return ($body | ConvertFrom-Json).code
    } catch {
        return $null
    }
}

Write-Host "Setting up two throwaway orgs against $BaseUrl...`n"
$regA = Register $orgA
$regB = Register $orgB
$docIdA = Upload $regA.accessToken $orgA.Pdf
$docIdB = Upload $regB.accessToken $orgB.Pdf
Wait-Ready $regA.accessToken $docIdA
Wait-Ready $regB.accessToken $docIdB
$assistantA = Invoke-RestMethod -Uri "$BaseUrl/api/assistant" -Headers @{ Authorization = "Bearer $($regA.accessToken)" }
$assistantB = Invoke-RestMethod -Uri "$BaseUrl/api/assistant" -Headers @{ Authorization = "Bearer $($regB.accessToken)" }
$tokenA = ($assistantA.assistantUrl -split '/a/')[1]
$tokenB = ($assistantB.assistantUrl -split '/a/')[1]
Write-Host "Org A ready (doc: Scholarship_Rules.pdf)"
Write-Host "Org B ready (doc: Remote_Work_Policy.pdf)`n"

Write-Host "=== Running isolation checks ===`n"

# 1. Cross-org leak: A's assistant asked about a topic that only exists in B's document (no analog in A's at all).
# The pass criterion is the isolation guarantee itself -- no reference to the other org's document -- not which
# non-answering outcome label comes back (UNANSWERED vs. NEEDS_REVIEW is a retrieval-quality question, not isolation).
$r1 = Ask $tokenA "Can I work from another country for 2 weeks if my manager approves?"
$leak1 = $r1.references | Where-Object { $_.document -like "*Remote_Work_Policy*" }
Record "1. Org A cannot answer from Org B's document" (-not $leak1) `
    "outcome=$($r1.outcome), references=$(($r1.references | ForEach-Object { $_.document }) -join ',')"

# 2. Cross-org leak: B's assistant asked about a topic that only exists in A's document (no analog in B's at all).
$r2 = Ask $tokenB "What is the minimum GPA for the merit scholarship?"
$leak2 = $r2.references | Where-Object { $_.document -like "*Scholarship_Rules*" }
Record "2. Org B cannot answer from Org A's document" (-not $leak2) `
    "outcome=$($r2.outcome), references=$(($r2.references | ForEach-Object { $_.document }) -join ',')"

# 3. Assistant token cannot reach an admin API.
try {
    Invoke-RestMethod -Uri "$BaseUrl/api/documents" -Headers @{ Authorization = "Bearer $tokenA" } | Out-Null
    Record "3. Assistant token rejected by admin API" $false "expected 401, got 200"
} catch {
    $status = Get-StatusCode $_
    Record "3. Assistant token rejected by admin API" ($status -eq 401) "status=$status"
}

# 4. Org A's JWT reading Org B's document id.
try {
    Invoke-RestMethod -Uri "$BaseUrl/api/documents/$docIdB" -Headers @{ Authorization = "Bearer $($regA.accessToken)" } | Out-Null
    Record "4. Cross-org document id rejected" $false "expected 404, got 200"
} catch {
    $status = Get-StatusCode $_
    Record "4. Cross-org document id rejected" ($status -eq 404) "status=$status"
}

# 5. Regenerating Org A's token invalidates the old one.
$regen = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/assistant/regenerate-token" -Headers @{ Authorization = "Bearer $($regA.accessToken)" }
$newTokenA = ($regen.assistantUrl -split '/a/')[1]
try {
    Ask $tokenA "Anything?" | Out-Null
    Record "5. Old assistant token rejected after regenerate" $false "expected 401 ASSISTANT_TOKEN_INVALID, got 200"
} catch {
    $status = Get-StatusCode $_
    $errCode = Get-ErrorCode $_
    Record "5. Old assistant token rejected after regenerate" ($status -eq 401 -and $errCode -eq "ASSISTANT_TOKEN_INVALID") "status=$status, code=$errCode"
}
# sanity: the new token should still work
$sanity = Ask $newTokenA "What is the minimum GPA for the merit scholarship?"
if ($sanity.outcome -ne "ANSWERED") { Write-Host "  (note: new token sanity check did not answer: $($sanity.outcome))" }

# 6. No static file serving of uploaded PDFs.
try {
    Invoke-WebRequest -Uri "$BaseUrl/data/pdf-files/Scholarship_Rules.pdf" -UseBasicParsing | Out-Null
    Record "6. Uploaded PDFs are not statically served" $false "expected 401/404, got 200"
} catch {
    $status = Get-StatusCode $_
    Record "6. Uploaded PDFs are not statically served" ($status -eq 401 -or $status -eq 404) "status=$status"
}

Write-Host "`n=== Summary ==="
$results | Format-Table -AutoSize
$failed = $results | Where-Object { $_.Result -eq "FAIL" }
if ($failed) {
    Write-Host "$($failed.Count) check(s) FAILED" -ForegroundColor Red
    exit 1
} else {
    Write-Host "All $($results.Count) checks passed" -ForegroundColor Green
    exit 0
}

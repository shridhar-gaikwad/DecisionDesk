<#
.SYNOPSIS
  Seeds the two sample-data organizations (Riverside University, Northwind Corp): registers each with
  an admin user, uploads its PDFs, waits for them to reach READY, and prints each assistant's URL and token.

.DESCRIPTION
  Run this against a running DecisionDesk backend (see docs/STATUS-AND-RUNBOOK.md §2.5 to start it).
  Safe to re-run: if an org's admin email is already registered, the script logs in instead of registering.

.PARAMETER BaseUrl
  The backend's base URL. Default: http://localhost:8080

.EXAMPLE
  .\seed.ps1
  .\seed.ps1 -BaseUrl http://localhost:8080
#>
param(
    [string]$BaseUrl = "http://localhost:8080"
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $MyInvocation.MyCommand.Path

$orgs = @(
    @{
        Name     = "Riverside University"
        Email    = "admin@riverside.sample"
        Password = "SampleData123!"
        Docs     = @("riverside-university/Scholarship_Rules.pdf", "riverside-university/Student_Leave_Policy.pdf", "riverside-university/Exam_Procedures.pdf")
    },
    @{
        Name     = "Northwind Corp"
        Email    = "admin@northwind.sample"
        Password = "SampleData123!"
        Docs     = @("northwind-corp/Employee_Leave_Policy.pdf", "northwind-corp/Remote_Work_Policy.pdf", "northwind-corp/Expense_Reimbursement.pdf")
    }
)

function Register-OrAuth($org) {
    try {
        $reg = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/register" -ContentType 'application/json' `
            -Body (@{ organizationName = $org.Name; email = $org.Email; password = $org.Password } | ConvertTo-Json)
        Write-Host "  registered $($org.Name)"
        return $reg.accessToken
    } catch {
        if ($_.Exception.Response.StatusCode.value__ -eq 409) {
            Write-Host "  $($org.Name) already registered, logging in instead"
            $login = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/auth/login" -ContentType 'application/json' `
                -Body (@{ email = $org.Email; password = $org.Password } | ConvertTo-Json)
            return $login.accessToken
        }
        throw
    }
}

function Upload-Document($jwt, $path) {
    Add-Type -AssemblyName System.Net.Http
    $client = New-Object System.Net.Http.HttpClient
    $client.DefaultRequestHeaders.Authorization = New-Object System.Net.Http.Headers.AuthenticationHeaderValue("Bearer", $jwt)
    $content = New-Object System.Net.Http.MultipartFormDataContent
    [byte[]]$bytes = [System.IO.File]::ReadAllBytes($path)
    $byteContent = New-Object System.Net.Http.ByteArrayContent(, $bytes)
    $byteContent.Headers.ContentType = [System.Net.Http.Headers.MediaTypeHeaderValue]::Parse("application/pdf")
    $fileName = Split-Path -Leaf $path
    $content.Add($byteContent, "file", $fileName)
    $resp = $client.PostAsync("$BaseUrl/api/documents", $content).GetAwaiter().GetResult()
    $body = $resp.Content.ReadAsStringAsync().GetAwaiter().GetResult()
    if (-not $resp.IsSuccessStatusCode) {
        Write-Host "    upload failed for $fileName : $body"
        return $null
    }
    return ($body | ConvertFrom-Json).document.id
}

function Wait-Ready($jwt, $documentIds) {
    $deadline = (Get-Date).AddMinutes(3)
    while ((Get-Date) -lt $deadline) {
        $docs = Invoke-RestMethod -Uri "$BaseUrl/api/documents" -Headers @{ Authorization = "Bearer $jwt" }
        $pending = $docs.documents | Where-Object { $documentIds -contains $_.id -and $_.status -eq "PROCESSING" }
        $failed = $docs.documents | Where-Object { $documentIds -contains $_.id -and $_.status -eq "FAILED" }
        if ($failed) {
            Write-Host "    FAILED: $($failed | ForEach-Object { $_.filename + ' (' + $_.errorCode + ')' })"
        }
        if (-not $pending) {
            return
        }
        Start-Sleep -Seconds 3
    }
    Write-Host "    timed out waiting for READY (continuing anyway)"
}

Write-Host "Seeding sample data against $BaseUrl`n"

$results = @()
foreach ($org in $orgs) {
    Write-Host "=== $($org.Name) ==="
    $jwt = Register-OrAuth $org
    $docIds = @()
    foreach ($relPath in $org.Docs) {
        $fullPath = Join-Path $root $relPath
        Write-Host "  uploading $relPath"
        $id = Upload-Document $jwt $fullPath
        if ($id) { $docIds += $id }
    }
    Write-Host "  waiting for processing..."
    Wait-Ready $jwt $docIds

    $assistant = Invoke-RestMethod -Uri "$BaseUrl/api/assistant" -Headers @{ Authorization = "Bearer $jwt" }
    $token = ($assistant.assistantUrl -split '/a/')[1]
    $results += [PSCustomObject]@{
        Organization  = $org.Name
        AdminEmail    = $org.Email
        AdminPassword = $org.Password
        AssistantUrl  = $assistant.assistantUrl
        AssistantToken = $token
    }
    Write-Host ""
}

Write-Host "=== Done ==="
$results | Format-List
Write-Host "Use questions.json's 'org' field to match each question to the right AssistantToken above."
Write-Host "Ask a question: Invoke-RestMethod -Method Post -Uri $BaseUrl/api/ask -ContentType 'application/json' -Body (@{ assistantToken = '<token>'; question = '...'; includeTrace = `$true } | ConvertTo-Json)"

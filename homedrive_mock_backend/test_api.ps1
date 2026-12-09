$baseUrl = "http://localhost:8080"
$uniqueUser = "demo_$(Get-Random)"
$testPassword = "TestPassword123!"

Write-Host "1) Health check"
Invoke-RestMethod -Method Get -Uri "$baseUrl/health" | ConvertTo-Json -Depth 5

Write-Host "`n2) Signup a new test user"
$signupBody = @{ username = $uniqueUser; password = $testPassword } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri "$baseUrl/user/register" -ContentType "application/json" -Body $signupBody | ConvertTo-Json -Depth 5

Write-Host "`n3) Signup the same user again (expected: status=false)"
Invoke-RestMethod -Method Post -Uri "$baseUrl/user/register" -ContentType "application/json" -Body $signupBody | ConvertTo-Json -Depth 5

Write-Host "`n4) Login with the correct password (expected: status=true)"
Invoke-RestMethod -Method Post -Uri "$baseUrl/user/login" -ContentType "application/json" -Body $signupBody | ConvertTo-Json -Depth 5

Write-Host "`n5) Login with the wrong password (expected: status=false)"
$wrongPasswordBody = @{ username = $uniqueUser; password = "WrongPassword!" } | ConvertTo-Json
Invoke-RestMethod -Method Post -Uri "$baseUrl/user/login" -ContentType "application/json" -Body $wrongPasswordBody | ConvertTo-Json -Depth 5

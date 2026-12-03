param(
    [ValidateRange(1, 100)]
    [int]$Count = 1,

    [string]$BaseUrl = 'http://127.0.0.1:8080'
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http

function New-TestWav {
    $sampleRate = 16000
    $sampleCount = 4000
    $dataSize = $sampleCount * 2
    $ascii = [System.Text.Encoding]::ASCII
    $stream = [System.IO.MemoryStream]::new()
    $writer = [System.IO.BinaryWriter]::new($stream)

    try {
        $writer.Write($ascii.GetBytes('RIFF'))
        $writer.Write([int](36 + $dataSize))
        $writer.Write($ascii.GetBytes('WAVEfmt '))
        $writer.Write([int]16)
        $writer.Write([int16]1) # PCM
        $writer.Write([int16]1) # mono
        $writer.Write([int]$sampleRate)
        $writer.Write([int]($sampleRate * 2))
        $writer.Write([int16]2)
        $writer.Write([int16]16)
        $writer.Write($ascii.GetBytes('data'))
        $writer.Write([int]$dataSize)

        for ($index = 0; $index -lt $sampleCount; $index++) {
            $angle = 2 * [Math]::PI * 440 * $index / $sampleRate
            $writer.Write([int16](8000 * [Math]::Sin($angle)))
        }

        return ,$stream.ToArray()
    }
    finally {
        $writer.Dispose()
    }
}

$wav = New-TestWav
$jobIds = [System.Collections.Generic.List[string]]::new()
$jobsUrl = "$($BaseUrl.TrimEnd('/'))/jobs"
$client = [System.Net.Http.HttpClient]::new()
$client.Timeout = [TimeSpan]::FromSeconds(30)

try {
    # Submit the whole batch before waiting, so it can reach several workers.
    for ($index = 0; $index -lt $Count; $index++) {
        $form = [System.Net.Http.MultipartFormDataContent]::new()
        $upload = [System.Net.Http.ByteArrayContent]::new($wav)
        $upload.Headers.ContentType = [System.Net.Http.Headers.MediaTypeHeaderValue]::new('audio/wav')
        $form.Add($upload, 'file', 'tone.wav')

        try {
            $response = $client.PostAsync($jobsUrl, $form).GetAwaiter().GetResult()
            try {
                $body = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
                if ([int]$response.StatusCode -ne 202) {
                    throw "POST /jobs returned HTTP $([int]$response.StatusCode). $body"
                }

                $jobId = ($body | ConvertFrom-Json).jobId
                if ([string]::IsNullOrWhiteSpace($jobId)) {
                    throw 'POST /jobs did not return a jobId.'
                }
                $jobIds.Add($jobId)
                Write-Host "Accepted $jobId"
            }
            finally {
                $response.Dispose()
            }
        }
        finally {
            $form.Dispose()
        }
    }

    $deadline = [DateTime]::UtcNow.AddSeconds(60)
    foreach ($jobId in $jobIds) {
        $fileUrl = "$jobsUrl/$([Uri]::EscapeDataString($jobId))/file"
        while ($true) {
            $response = $client.GetAsync($fileUrl).GetAwaiter().GetResult()
            try {
                $status = [int]$response.StatusCode
                if ($status -eq 200) {
                    $flac = $response.Content.ReadAsByteArrayAsync().GetAwaiter().GetResult()
                    if ($flac.Length -lt 4 -or [Text.Encoding]::ASCII.GetString($flac, 0, 4) -cne 'fLaC') {
                        throw "Job $jobId returned an invalid FLAC header."
                    }
                    Write-Host "Converted $jobId ($($flac.Length) bytes) $fileUrl"
                    break
                }
                if ($status -ne 202) {
                    $body = $response.Content.ReadAsStringAsync().GetAwaiter().GetResult()
                    throw "Job $jobId returned HTTP $status. $body"
                }
            }
            finally {
                $response.Dispose()
            }
            if ([DateTime]::UtcNow -ge $deadline) {
                throw "Timed out waiting for job $jobId."
            }
            Start-Sleep -Milliseconds 500
        }
    }
}
finally {
    $client.Dispose()
}

Write-Host "Verified $Count FLAC result(s)."

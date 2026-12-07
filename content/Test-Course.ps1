#requires -Version 7.5
[CmdletBinding()]
param(
    [string] $Path = (Join-Path $PSScriptRoot 'course.json'),
    [switch] $Starter,
    [switch] $VerifyJava
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false

function Assert-Course($Condition, [string] $Message) {
    if (-not $Condition) { throw $Message }
}

function Read-Json([string] $File) {
    Assert-Course ((Get-Item -LiteralPath $File).Length -le 16MB) 'Размер JSON превышает 16 МБ.'
    $strictUtf8 = [System.Text.UTF8Encoding]::new($false, $true)
    [System.IO.File]::ReadAllText((Resolve-Path -LiteralPath $File).Path, $strictUtf8) |
        ConvertFrom-Json -AsHashtable -DateKind String
}

function Test-Text($Value) {
    $Value -is [string] -and -not [string]::IsNullOrWhiteSpace($Value)
}

function Test-Integer($Value) {
    $Value -is [long] -and $Value -ge [int]::MinValue -and $Value -le [int]::MaxValue
}

function Assert-Fields($Record, [string[]] $Allowed, [string] $Label) {
    Assert-Course ($Record -is [System.Collections.IDictionary]) "Ожидался JSON-объект ($Label)."
    foreach ($field in $Record.Keys) {
        Assert-Course ($field -cin $Allowed) "Неизвестное поле $field ($Label)."
    }
}

function New-Index($Records, [string] $Label) {
    $index = [System.Collections.Generic.Dictionary[string, object]]::new([StringComparer]::Ordinal)
    foreach ($record in $Records) {
        Assert-Course ($record.id -is [string] -and $record.id -cmatch '\A[A-Za-z0-9][A-Za-z0-9_.-]{0,127}\z') "Некорректный ID ($Label)."
        Assert-Course ($index.TryAdd($record.id, $record)) "Повтор ID $($record.id) ($Label)."
    }
    return ,$index
}

function Assert-Order($Records, [string] $Label) {
    $orders = [System.Collections.Generic.HashSet[int]]::new()
    foreach ($record in $Records) {
        Assert-Course ((Test-Text $record.title) -and (Test-Integer $record.order) -and
            $record.order -gt 0 -and $orders.Add($record.order)) "Некорректные название или порядок ($Label)."
    }
}

function Assert-Options($Question) {
    $options = [System.Collections.Generic.HashSet[string]]::new([StringComparer]::Ordinal)
    Assert-Course ($Question.options -is [array] -and $Question.options.Count -in (2..12)) "Нужно 2–12 вариантов ($($Question.id))."
    foreach ($option in $Question.options) {
        Assert-Course ((Test-Text $option) -and $options.Add($option.Trim())) "Пустой или повторный вариант ($($Question.id))."
    }
    Assert-Course ((Test-Integer $Question.correctOption) -and $Question.correctOption -ge 0 -and
        $Question.correctOption -lt $Question.options.Count) "Неверный индекс варианта ($($Question.id))."
}

function Assert-Question($Question, $Topics) {
    Assert-Course ($Question.topicId -is [string] -and $Topics.ContainsKey($Question.topicId) -and
        (Test-Text $Question.prompt) -and (Test-Text $Question.explanation)) "Неполное задание ($($Question.id))."
    foreach ($field in 'code', 'jdk') {
        Assert-Course ($null -eq $Question[$field] -or $Question[$field] -is [string]) "Поле $field должно быть строкой ($($Question.id))."
    }
}

$course = Read-Json $Path
Assert-Fields $course @('schemaVersion', 'releaseVersion', 'levels', 'topics', 'tasks', 'diagnostics') 'курс'
Assert-Course ((Test-Integer $course.schemaVersion) -and $course.schemaVersion -eq 1) 'Версия схемы не поддерживается.'
Assert-Course ((Test-Integer $course.releaseVersion) -and $course.releaseVersion -gt 0) 'Нужен положительный номер выпуска.'
foreach ($key in 'levels', 'topics', 'tasks', 'diagnostics') {
    Assert-Course ($course[$key] -is [array] -and $course[$key].Count -gt 0) "Пустой или неверный раздел $key."
}
Assert-Course ($course.levels.Count -eq 4) 'В курсе должны быть четыре уровня.'
foreach ($level in $course.levels) {
    Assert-Fields $level @('id', 'title', 'order') 'уровень'
}
foreach ($topic in $course.topics) {
    Assert-Fields $topic @('id', 'levelId', 'title', 'order', 'theory') 'тема'
}
$questionFields = @('id', 'topicId', 'prompt', 'explanation', 'code', 'jdk', 'options', 'correctOption')
foreach ($task in $course.tasks) {
    Assert-Fields $task ($questionFields + 'format' + 'answer' + 'criteria') 'учебное задание'
}
foreach ($question in $course.diagnostics) {
    Assert-Fields $question ($questionFields + 'levelId' + 'difficulty') 'диагностика'
}
$levels = New-Index $course.levels 'уровни'
$topics = New-Index $course.topics 'темы'
$null = New-Index ($course.tasks + $course.diagnostics) 'задания'
Assert-Order $course.levels 'уровни'

$examples = @{}
$practice = $course.tasks | Group-Object -Property { $_.topicId } -AsHashTable -CaseSensitive
foreach ($topic in $course.topics) {
    Assert-Course ($topic.levelId -is [string] -and $levels.ContainsKey($topic.levelId) -and
        $topic.theory -is [array] -and $topic.theory.Count -gt 0 -and $practice.ContainsKey($topic.id)) "Неполная тема ($($topic.id))."
    for ($i = 0; $i -lt $topic.theory.Count; $i++) {
        $block = $topic.theory[$i]
        Assert-Fields $block @('text', 'code') "теория $($topic.id)"
        Assert-Course ((Test-Text $block.text) -and ($null -eq $block.code -or $block.code -is [string])) "Некорректная теория ($($topic.id))."
        if ($block.code) { $examples["$($topic.id):theory:$i"] = $block.code }
    }
}

foreach ($task in $course.tasks) {
    Assert-Question $task $topics
    foreach ($field in 'options', 'criteria') {
        if ($task.Contains($field)) {
            $values = $task[$field]
            Assert-Course ($values -is [array]) "Поле $field должно быть массивом строк ($($task.id))."
            foreach ($value in $values) {
                Assert-Course ($value -is [string]) "Поле $field должно быть массивом строк ($($task.id))."
            }
        }
    }
    Assert-Course ($null -eq $task.answer -or $task.answer -is [string]) "Поле answer должно быть строкой ($($task.id))."
    Assert-Course ($null -eq $task.correctOption -or (Test-Integer $task.correctOption)) "Поле correctOption должно быть целым числом ($($task.id))."
    Assert-Course ($task.format -is [string]) "Поле format должно быть строкой ($($task.id))."
    switch -CaseSensitive ($task.format) {
        'QUIZ' { Assert-Options $task }
        'CARD' { Assert-Course (Test-Text $task.answer) "Пустой ответ ($($task.id))." }
        'FREE' {
            Assert-Course ((Test-Text $task.answer) -and $task.criteria -is [array] -and
                $task.criteria.Count -gt 0) "Нужны эталон и критерии ($($task.id))."
            foreach ($criterion in $task.criteria) {
                Assert-Course (Test-Text $criterion) "Пустой критерий ($($task.id))."
            }
        }
        default { throw "Неверный формат ($($task.id))." }
    }
    if ($task.code) { $examples[$task.id] = $task.code }
}

foreach ($question in $course.diagnostics) {
    Assert-Question $question $topics
    Assert-Course ($question.levelId -is [string] -and $question.levelId -ceq $topics[$question.topicId].levelId -and
        $question.difficulty -is [string] -and $question.difficulty -cin ('BASIC', 'ADVANCED')) "Некорректная ступень или сложность ($($question.id))."
    Assert-Options $question
    if ($question.code) { $examples[$question.id] = $question.code }
}

foreach ($level in $course.levels) {
    $levelTopics = @($course.topics | Where-Object { $_.levelId -ceq $level.id })
    Assert-Course ($levelTopics.Count -ge 2) "На уровне должны быть минимум две темы ($($level.id))."
    Assert-Order $levelTopics $level.id
    $pools = @($course.diagnostics | Where-Object { $_.levelId -ceq $level.id } | Group-Object -CaseSensitive -Property { $_.topicId })
    Assert-Course ($pools.Count -eq 2) "Для диагностики нужны две темы ($($level.id))."
    foreach ($pool in $pools) {
        $basic = @($pool.Group | Where-Object { $_.difficulty -ceq 'BASIC' }).Count
        $advanced = $pool.Count - $basic
        Assert-Course ($basic -ge 2 -and $advanced -ge 1) "Недостаточно вопросов диагностики ($($pool.Name))."
        if ($Starter) {
            Assert-Course ($basic -eq 3 -and $advanced -eq 3) "Стартовый пул должен содержать 3 + 3 вопроса ($($pool.Name))."
        }
    }
}

if ($Starter) {
    Assert-Course ($course.topics.Count -eq 8 -and $course.tasks.Count -eq 96 -and
        $course.diagnostics.Count -eq 48) 'Некорректный состав стартового курса.'
    foreach ($topic in $course.topics) {
        $formats = $practice[$topic.id] | Group-Object -Property { $_.format } -AsHashTable
        Assert-Course ($formats.QUIZ.Count -eq 5 -and $formats.CARD.Count -eq 4 -and
            $formats.FREE.Count -eq 3) "Нужно 5 квизов, 4 карточки и 3 свободных ответа ($($topic.id))."
    }
}

Write-Output ("Структура курса корректна. Уровни: {0}, темы: {1}, задания: {2}, диагностика: {3}." -f
    $course.levels.Count, $course.topics.Count, $course.tasks.Count, $course.diagnostics.Count)

if ($VerifyJava) {
    $bundled = Join-Path $PSScriptRoot 'course.json'
    Assert-Course ((Resolve-Path -LiteralPath $Path).Path -eq (Resolve-Path -LiteralPath $bundled).Path) 'Запуск примеров разрешён только для доверенного курса из репозитория.'
    $expectations = Read-Json (Join-Path $PSScriptRoot 'course-code-checks.json')
    Assert-Course ($examples.Count -eq $expectations.Count) 'Список проверок должен покрывать каждый пример.'
    foreach ($id in $examples.Keys) {
        Assert-Course ($expectations.Contains($id)) "Нет проверки для примера $id."
    }
    Assert-Course ((javac -version 2>&1 | Out-String) -match 'javac 25(?:\.|\s)') 'Помести javac из JDK 25 в PATH.'
    Assert-Course ((java -version 2>&1 | Out-String) -match 'version "25(?:\.|")') 'Помести java из JDK 25 в PATH.'

    $temp = New-Item -Type Directory -Path (Join-Path ([System.IO.Path]::GetTempPath()) "java-teacher-$([guid]::NewGuid())")
    $source = Join-Path $temp.FullName 'Main.java'
    try {
        foreach ($id in ($examples.Keys | Sort-Object)) {
            $expected = $expectations[$id]
            $body = $examples[$id]
            [IO.File]::WriteAllText($source, "class Main {`n    public static void main(String[] args) throws Exception {`n$body`n    }`n}`n")
            $compileOutput = javac --release 25 '-J-Duser.language=en' -encoding UTF-8 -d $temp.FullName $source 2>&1
            $compiled = $LASTEXITCODE -eq 0
            if ($expected -eq 'compile') {
                Assert-Course (-not $compiled -and ($compileOutput -join "`n") -match 'error:') "Ожидалась ошибка компиляции ($id)."
                continue
            }
            Assert-Course $compiled "Ошибка компиляции ($id): $compileOutput"
            $output = (java -cp $temp.FullName Main 2>&1) -join "`n"
            $ran = $LASTEXITCODE -eq 0
            if ($expected.StartsWith('exception:')) {
                $exception = $expected.Substring('exception:'.Length)
                $exceptionPattern = [regex]::Escape($exception)
                Assert-Course (-not $ran -and $output -match "Exception in thread .*\.$exceptionPattern\b") "Ожидалось $exception ($id), получено: $output"
            } elseif ($expected.StartsWith('either:')) {
                Assert-Course ($ran -and $output -cin $expected.Substring('either:'.Length).Split(',')) "Недопустимый результат ($id): $output"
            } else {
                Assert-Course ($ran -and $output -ceq $expected) "Неверный результат ($id): ожидалось '$expected', получено '$output'."
            }
        }
    } finally {
        if ((Resolve-Path -LiteralPath $temp.FullName).Path -eq $temp.FullName -and
            $temp.Parent.FullName -eq ([System.IO.Path]::GetTempPath().TrimEnd([System.IO.Path]::DirectorySeparatorChar))) {
            Remove-Item -LiteralPath $temp.FullName -Recurse -Force
        }
    }
    Write-Output "JDK 25: проверено примеров — $($examples.Count)."
}

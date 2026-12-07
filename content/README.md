# Формат курса Java Teacher

`course.json` — исходник курса, который сборка копирует в APK. Пакет представляет собой JSON в UTF-8 размером до 16 МиБ. Резервная копия прогресса хранится в отдельном файле.

| Поле | Содержимое |
|---|---|
| `schemaVersion` | Версия формата, сейчас `1`. |
| `releaseVersion` | Положительный целочисленный номер выпуска. При изменении пакета увеличивай его. |
| `levels` | Четыре уровня с полями `id`, `title`, `order`. |
| `topics` | Темы с полями `id`, `levelId`, `title`, `order`, `theory`. В каждом блоке теории есть `text` и при необходимости `code`. |
| `tasks` | Учебные задания с `id`, `topicId`, `format`, `prompt`, `explanation`. |
| `diagnostics` | Самостоятельный пул с `id`, `topicId`, `levelId`, `difficulty`, `prompt`, `options`, `correctOption`, `explanation`. |

Положительные номера порядка уникальны для уровней и уникальны среди тем одного уровня. В каждом уровне минимум две темы. Диагностический пул использует две темы на уровень, для каждой нужны минимум два вопроса `BASIC` и один `ADVANCED`. В стартовом выпуске для каждой темы их по три каждого типа.

Квиз `QUIZ` и диагностический вопрос содержат 2–12 разных непустых вариантов `options` и единственный правильный индекс `correctOption`, считая от нуля. Карточка `CARD` содержит `answer`. Свободный ответ `FREE` содержит `answer` и непустой массив `criteria`. У заданий и вопросов могут быть `code` и `jdk`. Базовая версия — Java 25. Укажи в `jdk` конкретную версию или реализацию, если от неё зависит ответ.

Сохраняй прежние идентификаторы при исправлениях уже опубликованных заданий и тем. Для нового задания назначай новый ID. Допустимы латинские буквы и цифры, после первого символа также допустимы `_`, `-`, `.`. Длина ID — до 128 символов. Учебные и диагностические ID уникальны в общей области.

Сокращённый пример с одной темой и заданием. Полный импортируемый пакет можно взять из [course.json](course.json).

```json
{
  "schemaVersion": 1,
  "releaseVersion": 2,
  "levels": [{"id": "basics", "title": "Основы Java", "order": 1}],
  "topics": [{
    "id": "types", "levelId": "basics", "title": "Типы и операторы", "order": 1,
    "theory": [{"text": "Деление двух int отбрасывает дробную часть."}]
  }],
  "tasks": [{
    "id": "types-quiz-1", "topicId": "types", "format": "QUIZ",
    "prompt": "Что напечатает программа?",
    "code": "double result = 5 / 2;\nSystem.out.println(result);",
    "options": ["2.0", "2.5", "3.0", "0"], "correctOption": 0,
    "explanation": "Деление двух int отбрасывает дробную часть, после чего 2 расширяется до 2.0."
  }],
  "diagnostics": [{
    "id": "types-diagnostic-basic-1", "topicId": "types", "levelId": "basics",
    "difficulty": "BASIC", "prompt": "Что получится из 9 / 4 при двух операндах int?",
    "options": ["2.25", "2", "3", "Исключение"], "correctOption": 1,
    "explanation": "При делении int дробная часть отбрасывается."
  }]
}
```

## Проверка с компьютера

Запускай из корня репозитория в PowerShell 7.5 или новее.

```powershell
pwsh -NoProfile -File content/Test-Course.ps1 -Path C:\Courses\course-v2.json
pwsh -NoProfile -File content/Test-Course.ps1 -Starter -VerifyJava
```

Первая команда проверяет содержимое пакета перед импортом. Вторая дополнительно проверяет точный состав стартового выпуска и компилирует каждый фрагмент из поля `code` доверенного встроенного курса. Для второй команды `java` и `javac` должны указывать на JDK 25. Скрипт помещает фрагмент в `main`, проверяет ожидаемый вывод, ожидаемое исключение или отказ компиляции. Для примеров с неопределённым порядком проверяется принадлежность фактического вывода к допустимым результатам. Ожидания хранятся в [course-code-checks.json](course-code-checks.json).

## Спецификации

- Потоки, мониторы и happens-before. [JLS 25, глава 17](https://docs.oracle.com/javase/specs/jls/se25/html/jls-17.html)
- Области памяти и кадры абстрактной JVM. [JVMS 25, глава 2](https://docs.oracle.com/javase/specs/jvms/se25/html/jvms-2.html)
- Контракты равенства, хеширования и монитора объекта. [Java SE 25, Object](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/Object.html)
- Организация кучи G1 в HotSpot. [JDK 25, Garbage-First GC](https://docs.oracle.com/en/java/javase/25/gctuning/garbage-first-g1-garbage-collector1.html)

# Лабораторна робота №4 — Високопродуктивні сервіси на віртуальних потоках

**Дисципліна:** Технології розробки на платформі Java (КПІ ім. Ігоря Сікорського)
**Тема:** Virtual Threads & Performance Benchmarking на Java 25 LTS.

## Розрахунок варіанта

```
N = 14 (номер залікової книжки)
V = N mod 3 = 14 mod 3 = 2
```

**Варіант V = 2 — Фінансовий скоринг позичальників.**

## Опис проєкту

Сервіс `FinancialScoringEngine` приймає кредитну заявку `CreditRequest` і виконує такі кроки:

1. **Валідація** (`CreditRequestValidator`): ІПН `\d{10}`, сума `[1000.00, 1000000.00]` UAH,
   строк `[1, 120]` місяців. Порушення будь-якого правила дає `IllegalArgumentException`.
2. **Паралельне опитування** трьох агентств: `BureauCreditHistory`, `BankInternalScoring`,
   `BlacklistRegistry`. Кожне з них імітує блокуюче I/O через `Thread.sleep(300..700 мс)`
   і повертає `RiskScore(agencyName, score ∈ [300, 850], isBlacklisted)`.
3. **Рішення** (`ScoringPolicy`):
   * `finalScore = (score1 + score2 + score3) / 3`;
   * якщо хоча б одне агентство повернуло `isBlacklisted == true`, то `approved = false` і `finalScore = 0`;
   * інакше `approved = finalScore >= 650`.
4. **Вердикт** `ScoringVerdict` з `traceId = "TRACE-FIN-" + UUID` та виміряним `processingTimeMs`.

**Обробка збоїв I/O.** Агентство з ймовірністю 2% кидає `AgencyUnavailableException` (імітація
мережевого збою). Завислий виклик скасовується за таймаутом через `Future.cancel(true)`. Без повного
набору оцінок ризик оцінити не можна, тому заявка консервативно відхиляється (`approved = false`,
`finalScore = 0`), а сервіс працює далі без винятку для клієнта.

### Три реалізації одного сценарію

| Клас | Модель | Як виконуються виклики агентств |
|---|---|---|
| `ThreadPoolScoringEngine` | Платформні потоки | `ThreadPoolExecutor` з фіксованою кількістю потоків ОС; `submit()` + `Future.get(timeout)` |
| `CompletableFutureScoringEngine` | Асинхронні ланцюжки | `supplyAsync(..., executor)` → `handle()` → `CompletableFuture.allOf()` → `thenApply()`; метод `evaluateRequestAsync()` не блокує викликача |
| `VirtualThreadScoringEngine` | Віртуальні потоки | `try (var ex = Executors.newVirtualThreadPerTaskExecutor()) { ... }`: кожен виклик у новому віртуальному потоці |

У `VirtualThreadScoringEngine` executor створюється на кожну заявку в `try-with-resources`.
Метод `close()` чекає на всі підзадачі, тож жоден віртуальний потік не переживає заявку (немає
витоків). Таймаут разом із `cancel(true)` перериває завислі виклики, тож сервіс не зависає. Ці
властивості перевіряють тести `hungAgencyIsCancelledByTimeout` та
`virtualThreadsHandleThousandsOfConcurrentRequests`.

### Структура

```
src/main/java/ua/kpi/comsys/vthreads/
    CreditRequest, RiskScore, ScoringVerdict      — моделі (records)
    FinancialScoringEngine                        — API сервісу
    CreditRequestValidator, ScoringPolicy         — валідація та бізнес-правила
    ScoringAgency, SimulatedScoringAgency         — агентства (імітація I/O)
    AgencyUnavailableException, ScoringInterruptedException, AgencyResults
    ThreadPoolScoringEngine                       — модель 1
    CompletableFutureScoringEngine                — модель 2
    VirtualThreadScoringEngine                    — модель 3
    PerformanceBenchmarkMain, BenchmarkResult     — бенчмарк
src/test/java/ua/kpi/comsys/vthreads/             — JUnit-тести
```

## Запуск

Потрібен JDK 17+ для запуску Gradle. JDK 25 для компіляції підтягне toolchain
(плагін `foojay-resolver-convention`).

```bash
./gradlew build      # компіляція + тести
./gradlew test       # лише тести
./gradlew run        # бенчмарк: 1 000 запитів warm-up + 10 000 запитів, ~6 хв
```

Параметри бенчмарку (необов'язкові):

```bash
./gradlew run --args="requests=10000 warmup=1000 pool=100 failure=0.02"
./gradlew run --args="pool=10"   # пул як у прикладі методички; ~25 хв на кожну модель на платформних потоках
```

## Методика бенчмаркінгу

Для кожного з трьох підходів `PerformanceBenchmarkMain` виконує:

1. **Warm-up Phase:** 1 000 запитів для прогріву JIT.
2. **Execution Phase:** 10 000 запитів подаються одночасно, програма чекає завершення кожного.
3. **Метрики:**
   * **Throughput** = кількість запитів / тривалість фази (ops/sec);
   * **Latency p50/p95/p99** (nearest-rank) — від подання запиту до отримання вердикту.
     Сюди входить очікування в черзі пулу, тобто це затримка, яку бачить клієнт;
   * **Peak Thread Count**: `ManagementFactory.getThreadMXBean().getPeakThreadCount()`, скинутий
     через `resetPeakThreadCount()` перед фазою. Рахуються лише платформні потоки;
   * **Heap Usage**: `(totalMemory() − freeMemory()) / (1024 * 1024)` одразу після фази, а також
     пікове значення, яке фоновий потік вимірює кожні 20 мс.

Як подаються запити в кожній моделі:
* ThreadPool: пул запитів (N платформних потоків) викликає `evaluateRequest`, а той розсилає
  виклики агентств у власний пул (N потоків);
* CompletableFuture: `evaluateRequestAsync` (N потоків для викликів агентств, без блокування на рівні запиту);
* Virtual Threads: thread-per-request на `newVirtualThreadPerTaskExecutor()`.

Розмір пулу за замовчуванням N = 100. З N = 10 (приклад з методички) теоретична пропускна
здатність платформних моделей становить лише 10 / (3 × 0,5 с) ≈ 6,7 запиту/с, і фаза з 10 000
запитів триває близько 25 хвилин. Висновки при цьому ті самі, лише різниця ще більша.

## Результати

Середовище: OpenJDK 25.0.5 LTS, 12 CPU, Windows. Параметри запуску: `requests=10000 warmup=1000 pool=100 failure=0.02`.

| Підхід | Total, мс | Throughput, ops/s | p50, мс | p95, мс | p99, мс | Peak threads | Heap, МБ (пік) |
|---|---:|---:|---:|---:|---:|---:|---:|
| ThreadPoolExecutor (100 потоків) | 150 749 | 66.3 | 75 470 | 143 106 | 149 128 | 208 | 65 (65) |
| CompletableFuture (100 потоків) | 151 021 | 66.2 | 75 622 | 143 319 | 149 448 | 108 | 33 (33) |
| **Virtual Threads** | **981** | **10 189.7** | **738** | **831** | **910** | **22** | 85 (85) |

Віртуальні потоки дають у **~154 рази** більшу пропускну здатність і в **~164 рази** нижчу p99 latency.
В усіх трьох підходах схвалено приблизно 19% заявок, решту відхилено. Бізнес-результат однаковий.

<details>
<summary>Повний вивід консолі</summary>

```
=== Financial Scoring Benchmark (Java 25.0.5.1+2-LTS, 12 CPU) ===
requests=10000, warmup=1000, platform pool size=100, agency failure probability=0.02

>>> ThreadPoolExecutor (100 platform threads)
    Warm-up phase: 1000 requests...
    Warm-up done in 15313 ms
    Execution phase: 10000 requests...
    Done: 150749 ms, 66.3 ops/sec, p50=75470 ms, p95=143106 ms, p99=149128 ms, peak threads=208, heap=65 MB (peak 65 MB)

>>> CompletableFuture (100 platform threads)
    Warm-up phase: 1000 requests...
    Warm-up done in 15413 ms
    Execution phase: 10000 requests...
    Done: 151021 ms, 66.2 ops/sec, p50=75622 ms, p95=143319 ms, p99=149448 ms, peak threads=108, heap=33 MB (peak 33 MB)

>>> Virtual Threads (thread-per-task)
    Warm-up phase: 1000 requests...
    Warm-up done in 805 ms
    Execution phase: 10000 requests...
    Done: 981 ms, 10189.7 ops/sec, p50=738 ms, p95=831 ms, p99=910 ms, peak threads=22, heap=85 MB (peak 85 MB)

=== Comparative report (Execution Phase) ===
Approach                                    Total, ms   Throughput   p50, ms   p95, ms   p99, ms   max, ms  Threads   Heap, MB Heap pk,MB   ok/rejected/fail
ThreadPoolExecutor (100 platform threads)      150749         66.3     75470    143106    149128    150730      208         65         65        1922/8078/0
CompletableFuture (100 platform threads)       151021         66.2     75622    143319    149448    150954      108         33         33        1885/8115/0
Virtual Threads (thread-per-task)                 981      10189.7       738       831       910       944       22         85         85        1897/8103/0
Virtual Threads vs ThreadPoolExecutor (100 platform threads): throughput x153.6, p99 latency x163.9 lower
Virtual Threads vs CompletableFuture (100 platform threads): throughput x153.9, p99 latency x164.2 lower
```
</details>

## Аналіз результатів

**1. Пропускна здатність платформних моделей обмежена розміром пулу.** Кожен виклик агентства
тримає потік ОС зайнятим увесь час `sleep`, у середньому 500 мс. Одна заявка — це 3 виклики.
Звідси теоретична стеля: 100 / (3 × 0,5 с) ≈ 66,7 запиту/с. Виміряно 66,3 ops/s, тобто майже
точно стелю. 12 ядер процесора при цьому простоюють: обмеженням є кількість потоків, а не обчислення.

**2. CompletableFuture не вирішує проблему блокуючого I/O.** Ланцюжок `supplyAsync → allOf → thenApply`
справді не блокує потік-викликач. Тому пік потоків тут 108 проти 208: окремого пулу запитів немає.
Але сам блокуючий виклик однаково займає потік пулу, тож пропускна здатність така сама: 66,2 ops/s.
Асинхронність допомагає лише тоді, коли неблокуючим є саме I/O (NIO, реактивні драйвери).

**3. Затримку в платформних моделях визначає черга.** Сама обробка однієї заявки триває
~600 мс: це максимум із трьох затримок по 300–700 мс. Проте p50 ≈ 75 с, а p99 ≈ 149 с, бо запити
чекають на вільний потік у черзі `LinkedBlockingQueue`. У віртуальних потоків черги немає:
p50 = 738 мс, p99 = 910 мс, що близько до теоретичного мінімуму.

**4. Потоки ОС.** Для 10 000 одночасних заявок, тобто 30 000 одночасних блокуючих викликів,
віртуальна модель використала лише **22** платформні потоки. Це main, службові потоки JVM і
потоки-носії `ForkJoinPool`, яких приблизно стільки, скільки ядер (12). Під час `Thread.sleep()`
віртуальний потік відмонтовується від носія, і той виконує інші задачі. Щоб отримати таку саму
паралельність на платформних потоках, знадобилося б ~30 000 потоків ОС по ~1 МБ стеку кожен,
тобто ~30 ГБ віртуальної пам'яті, і дороге перемикання контексту.

**5. Heap.** У віртуальної моделі використання heap найвище: 85 МБ проти 33–65 МБ. Стеки віртуальних
потоків зберігаються в heap як об'єкти `StackChunk`, а в піку одночасно живуть ~40 000 віртуальних
потоків (10 000 запитів + 30 000 викликів агентств). Це кілька кілобайтів на потік замість
мегабайта нативного стеку на платформний потік, і цю пам'ять звільняє GC. Платформні моделі
одночасно обробляють не більше 100 заявок, решта чекає в черзі, тому корисних даних у них мало.
Їхні 33–65 МБ — це переважно ще не зібране сміття за 150 с роботи. Формула
`totalMemory() − freeMemory()` враховує всі об'єкти, які GC ще не прибрав, тому ця метрика шумна.
Важливо інше: навіть з 40 000 потоків heap віртуальної моделі лишився в межах десятків мегабайт.

**Висновок.** Для I/O-bound сервісів з десятками тисяч одночасних запитів віртуальні потоки Java 25
дають пропускну здатність на 2 порядки вищу, ніж пул платформних потоків чи `CompletableFuture`
з блокуючими викликами. Код при цьому лишається простим, синхронним і зручним для налагодження.
Платформні пули доречні для CPU-bound задач (розмір пулу ≈ кількості ядер), а `CompletableFuture`
— для композиції справді неблокуючих асинхронних операцій.

## Тести

```bash
./gradlew test
```

| Клас | Що перевіряє |
|---|---|
| `CreditRequestValidatorTest` | граничні значення та всі правила матриці валідації (`IllegalArgumentException`) |
| `ScoringPolicyTest` | середній бал і поріг 650, стоп-фактор чорного списку, відсутня відповідь агентства, `TRACE-FIN-`, діапазон `RiskScore` |
| `ScoringEnginesTest` | однаковий результат усіх трьох реалізацій; паралельність викликів (< 3 × затримка); збій агентства; синхронна валідація в `CompletableFuture`; скасування завислого агентства за таймаутом; 5 000 одночасних заявок на віртуальних потоках |

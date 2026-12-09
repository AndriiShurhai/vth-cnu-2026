# ADR 004 — Злиття `rank-calculator-service` із `match-analytics-service` (Укрупнення меж мікросервісів)

**Статус:** Proposed  
**Дата:** 2026-12-09  
**Область:** межі мікросервісів (Bounded Contexts), `match-analytics-service`, `rank-calculator-service`, Google Cloud Run  

---

## Контекст (Context)

У поточній трисервісній архітектурі **Valorant Tactical Hub** (`roster-service`, `match-analytics-service`, `rank-calculator-service`) розрахунок рейтингових очок (`DeltaRR` та `tierStatus`) винесений в окремий stateless-мікросервіс `rank-calculator-service`, який не має власної бази даних і викликається виключно синхронно через внутрішній REST-ендпоінт `POST /internal/v1/calculate-rating` із `match-analytics-service` під час обробки `POST /api/v1/matches/submit`.

Після аналізу поведінки системи в умовах Serverless-розгортання у **Google Cloud Run** (`min-instances=0`) виявлено низку вузьких місць (*Nano-service trap*):

1. **Каскадний холодний старт (Cascading Cold Start):** При відсутності трафіку протягом ~10–15 хвилин усі три контейнери Cloud Run масштабуються в нуль (`min-instances=0`), а compute-вузол Neon PostgreSQL засинає через 5 хвилин. Навіть за наявності фонового `prewarmCloudServices()` з клієнтського SPA (який будить лише публічні `roster-service` та `match-analytics-service`), внутрішній `rank-calculator-service` залишається «сплячим» аж до моменту натискання **Submit Game Result**. Це додає зайві ~3–5 секунд холодного старту JVM третього контейнера прямо в критичний шлях збереження матчу.
2. **Зайвий синхронний мережевий стрибок (IPC Latency & Retries):** Поточна реалізація `RatingPolicy` — це чиста детермінована математична функція в пам'яті (кілька мікросекунд CPU), обгорнута в HTTP/JSON серіалізацію, TLS-рукостискання між контейнерами Cloud Run та механізм `@Retryable(attempts = "3", delay = "1s", multiplier = "2.0")`. Мережеві витрати перевищують час самого обчислення більш ніж у 10 000 разів.
3. **Тісна зв'язність життєвого циклу:** `rank-calculator-service` не має жодного іншого споживача, крім `match-analytics-service`. Будь-яке розширення вхідних параметрів матчу (наприклад, додавання економічного рейтингу чи кількості first-bloods) вимагає синхронної зміни DTO та одночасного релізу обох сервісів.

---

## Архітектурний аналіз за чотирма критеріями

### 1. DDD Bounded Contexts та темп змін (Volatility)
- **Єдина мова (Ubiquitous Language):** Поняття `MatchStats` (`isWin`, `roundMargin`, `kills`, `deaths`, `assists`, `combatScore`, `isAfk`), `DeltaRR` та `tierStatus` органічно належать до єдиного обмеженого контексту **Match & Competitive Analytics Context**. У доменній моделі `Match` (створеній у `match-analytics-service`) `DeltaRR` уже виступає невід'ємним Value Object агрегату матчу.
- **Темп змін (Volatility):** Поки формула `RatingPolicy` є простою евристичною функцією на Java (без окремої Python/ML-команди чи GPU-інференсу), правила валідації статистики матчу (`deaths <= 24`, `roundMargin 1..13`) та формула `DeltaRR` змінюються з однаковою частотою і тією самою командою розробників. Отже, тримати їх як окремий мережевий сервіс передчасно (порушення *KISS* та *YAGNI*). Щоб зберегти відкритість до майбутнього виділення (якщо з'явиться ML-скоринг), `RatingPolicy` залишається ізольованим **Domain Service / Port** усередині `match-analytics-service`.

### 2. Модель масштабованості Scale Cube (осі X, Y, Z)
- **Вісь Y (Функціональна декомпозиція):** Система переходить від 3 до **2 макро-сервісів** за справжніми бізнес-контекстами: `roster-service` (тактичний драфт, ролі, стан-машина `DRAFT ⇄ LOCKED → ARCHIVED`) та `match-analytics-service` (фіксація результатів, обчислення `DeltaRR` у процесі JVM та історія матчів).
- **Вісь X (Горизонтальне клонування):** Оскільки `RatingPolicy` є чистою функцією без стану (stateless CPU-обчислення з складністю `O(1)`), вона не створює додаткового тиску на пам'ять чи CPU контейнера `match-analytics-service`. Автомасштабування Cloud Run (`--max-instances=3`, concurrency) однаково ефективно клонує об'єднаний stateless-процес по осі X.
- **Вісь Z (Партиціювання даних):** Злиття ніяк не погіршує масштабування даних по осі Z, оскільки `rank-calculator-service` не мав власної БД, а принцип **Database per Service** між `roster_db` та `analytics_db` залишається повністю недоторканим.

### 3. Мережеві витрати, відмовостійкість та холодний старт
- **Скорочення синхронного ланцюжка:** Під час `POST /api/v1/matches/submit` кількість міжсервісних мережевих викликів зменшується з **3 до 2** (залишаються лише перевірка статусу та архівація в `roster-service`; виклик `POST /internal/v1/calculate-rating` замінюється прямим in-process викликом методу `RatingPolicy.calculate(stats)` за `< 0.01 мс`).
- **Усунення каскадного холодного старту:** Повністю зникає затримка пробудження третього Cloud Run контейнера (`rank-calculator-service`), а обидва активні сервіси (`roster-service` і `match-analytics-service`) гарантовано прогріваються клієнтським `prewarmCloudServices()` через `GET /api/v1/health` одразу при відкритті сторінки.
- **Підвищення надійності (CAP / Fault Tolerance):** Зменшується ймовірність мережевого тайм-ауту або часткової відмови (`502/503`) посеред оркестрації Саги. Зникає потреба в `@Retryable` та `RankCalculatorClient`.

### 4. Когнітивне навантаження та операційна складність
- **Менше інфраструктурних артефактів:** Кількість Gradle-підпроєктів, Jib Docker-образів у Google Artifact Registry (`cnu-repo`) та сервісів Cloud Run зменшується з **3 до 2** (економія ~33% обсягу реєстру образів у межах безкоштовного ліміту `0.5 ГБ`).
- **Спрощення деплою та конфігурації:** Із `Makefile` прибирається окремий крок деплою `rank-calculator-service` та змінні оточення `RANK_CALCULATOR_URL` / `RANK_SERVICE_URL`.
- **Когнітивне навантаження:** Розробникам однієї *Two-Pizza* команди простіше підтримувати та тестувати доменну логіку матчу і рейтингу в єдиному модулі без дублювання DTO (`MatchSubmissionRequest` ↔ `RankCalculationRequest`) та мокування HTTP-клієнта.

---

## Рішення (Decision)

Об'єднати модуль `rank-calculator-service` із `match-analytics-service`, перенісши логіку розрахунку рейтингу всередину доменного ядра сервісу аналітики матчів:

1. **Нові межі сервісів та модульна ізоляція (Modular Monolith boundary всередині сервісу):**
   - Перенести інтерфейс `RatingPolicy` (як доменний порт / стратегію розрахунку) та його реалізацію `CompetitiveRatingPolicy` (`@Singleton` бін через `jakarta.inject`) у пакет `ua.cdu.edu.fotius.fspm.valorant.analytics.domain.policy` модуля `match-analytics-service`.
   - Інжектувати `RatingPolicy` напряму в `MatchApplicationService` замість мережевого адаптера `RankCalculatorClient`.
   - Видалити HTTP-клієнт `RankCalculatorClient` та окремий сервіс розгортання `rank-calculator-service` з конвеєра `deploy-cloud`.
2. **Контракти взаємодії (`open-api/openapi.yaml`):**
   - Публічні контракти для `Frontend SPA` (`GET/POST/PUT/DELETE /api/v1/rosters/**`, `POST /api/v1/matches/submit`, `GET /api/v1/matches/history/{playerId}`, `GET /api/v1/health`) та HATEOAS `_links` залишаються **100% незмінними** (нуль Breaking Changes для клієнта).
   - Внутрішній RPC-ендпоінт `POST /internal/v1/calculate-rating` виводиться з експлуатації (*Deprecated / Removed*), оскільки зовнішніх споживачів у нього немає.
3. **Зберігання даних:**
   - Схема `analytics_db` (`matches`, `match_players` з полями `delta_rr` та `tier_status`) і схема `roster_db` залишаються без змін; ізоляція **Database per Service** між двома сервісами повністю зберігається.

---

## Наслідки (Consequences & Trade-offs)

### Переваги (`+`)
- `+` **Усунення мережевої затримки та холодного старту 3-го контейнера:** Розрахунок `DeltaRR` виконується в пам'яті JVM за мікросекунди замість мережевого виклику з потенційним 3–5 с cold start у Cloud Run.
- `+` **Вища відмовостійкість Саги `submitMatch`:** На одну точку мережевої відмови менше під час фіксації матчу (немає ризику відмови між `calculateRating` та `archiveRoster`).
- `+` **Зменшення витрат хмарних квот і часу CI/CD:** На один Jib-образ менше в Artifact Registry (~100 МБ економії з 500 МБ Free Tier), швидша збірка `./gradlew build` та простіший `make deploy-cloud`.
- `+` **Усунення дублювання коду (DRY):** Зникає дублювання рекордів `RankCalculationRequest` / `RankCalculationResponse` та валідаційних правил між двома сервісами.
- `+` **Збереження чистоти архітектури (DIP):** Завдяки інжекції інтерфейсу `RatingPolicy` через `jakarta.inject`, за потреби переходу на окремий Python/ML-сервіс у майбутньому достатньо буде замінити in-memory `@Singleton`-реалізацію на HTTP/gRPC-адаптер без зміни `MatchApplicationService`.

### Компроміси та свідомо прийняті мінуси (`-`)
- `-` **Втрата незалежного релізу формули рейтингу:** Будь-яке балансне оновлення коефіцієнтів `RatingPolicy` тепер вимагає перезбірки й передеплою `match-analytics-service` (частково нівелюється винесенням вагових коефіцієнтів у конфігурацію `application.yml` / змінні оточення).
- `-` **Обмеження Polyglot-стеку для формули RR:** Поки `RatingPolicy` живе всередині JVM-процесу `match-analytics-service`, для розрахунку рейтингу не можна напряму використати Python ML-бібліотеки (`scikit-learn`, `PyTorch`) без повторного виділення сервісу.
- `-` **Спільний пул ресурсів CPU/RAM:** Обчислення рейтингу ділить ліміт `512Mi RAM` та vCPU із роботою HikariCP/JDBI у `match-analytics-service` (прийнятно для поточної арифметичної формули `O(1)`, але потребуватиме перегляду у разі появи важких статистичних симуляцій).

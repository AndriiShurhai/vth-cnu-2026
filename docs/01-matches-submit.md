# UML Activity Diagram (Swim Lanes) — `POST /api/v1/matches/submit`

Наскрізна діаграма діяльності (UML Activity Diagram із вертикальними доріжками відповідальності — **Swim Lanes**) для бізнес-процесу подачі результатів матчу (`POST /api/v1/matches/submit`) у системі **Valorant Tactical Hub**.

## Архітектурний контекст

Оскільки мікросервіси дотримуються принципу **Database per Service** (`roster_db` та `analytics_db` фізично ізольовані, а `rank-calculator-service` є stateless-рушієм), фіксація матчу не може бути виконана в одній розподіленій ACID-транзакції БД (2PC). Натомість `MatchApplicationService` виступає **оркестратором Саги (Orchestration-based Saga)**:

1. **HATEOAS-навігація:** Клієнт (`Frontend SPA`) не хардкодить адресу сервісу аналітики, а переходить за гіперпосиланням `_links.submit_match`, яке `roster-service` емітує лише для ростеру у стані `LOCKED`.
2. **Fail-Fast перевірка стану:** Перед розрахунком рейтингу `match-analytics-service` перевіряє наявність `Bearer` JWT-токена (`401 Unauthorized`) та опитує `GET /api/v1/rosters/{id}` (`ARCHIVED` → `409 Conflict`; `DRAFT` / `404` / `401` / `403` → `400 Bad Request`; `LOCKED` → продовження).
3. **Розрахунок рейтингу та доменна валідація:** Викликається `POST /internal/v1/calculate-rating` у `rank-calculator-service`, після чого створюється й валідується доменний агрегат `Match.record(...)`.
4. **Архівація перед записом та компенсаційний відкат (Saga Compensation):** Спершу викликається `POST /api/v1/rosters/{id}/archive` (захист від повторної відправки та race condition — `409 Conflict`). Далі виконується локальна ACID-транзакція в `analytics_db` (`INSERT INTO matches` + `INSERT INTO match_players`). Якщо транзакція БД завершується збоєм, оркестратор виконує компенсуючу дію `POST /api/v1/rosters/{id}/unarchive` і повертає клієнту стандартизований `ErrorDto` зі статусом `500 Internal Server Error`.
5. **Re-GET оновлення стану UI:** Після успішної відповіді `200 OK` клієнт відображає картку `DeltaRR` та викликає повторний `GET /api/v1/rosters/{id}`, отримуючи оновлені HAL `_links` для стану `ARCHIVED`.

---

## Експортована діаграма

![UML Activity Diagram — POST /api/v1/matches/submit](./01-matches-submit.png)

---

## Вихідний код діаграми (PlantUML)

```plantuml
@startuml
title Valorant Tactical Hub — POST /api/v1/matches/submit (Swim Lanes & Compensating Saga)

skinparam backgroundColor #FFFFFF
skinparam shadowing false
skinparam defaultFontName "Inter"
skinparam defaultFontSize 12
skinparam ArrowColor #334155
skinparam ActivityBackgroundColor #F8FAFC
skinparam ActivityBorderColor #475569
skinparam ActivityDiamondBackgroundColor #FEF3C7
skinparam ActivityDiamondBorderColor #D97706
skinparam SwimlaneTitleFontStyle bold
skinparam SwimlaneTitleFontSize 13
skinparam SwimlaneBorderColor #94A3B8

|Frontend SPA (Client)|
start
:Користувач заповнює форму звіту матчу
та натискає **Submit Game Result**;
:Перехід за HAL `_links.submit_match`
**POST /api/v1/matches/submit**
Header: `Authorization: Bearer <token>`;

|match-analytics-service|
:Прийом **POST /api/v1/matches/submit**
(`MatchController.submitMatch`, `@ExecuteOn(BLOCKING)`);

if (Заголовок `Authorization` присутній\nі починається з `"Bearer "`?) then ([ні])
  :Викинути `HttpStatusException`
  (**401 Unauthorized**);
  |Frontend SPA (Client)|
  :Рендер червоної картки помилки
  (**401 Unauthorized**);
  stop
else ([так])
  |match-analytics-service|
  :Запит стану ростеру через `RosterServiceClient`
  **GET /api/v1/rosters/{id}** (`Bearer <token>`);
endif

|roster-service|
:Перевірка JWT у `JwtAuthenticationFilter`;
if (JWT-токен валідний та дозволений?) then ([ні: 401 / 403])
  :Повернути **401 Unauthorized** / **403 Forbidden** (`ErrorDto`);
else ([так])
  :Обробка **GET /api/v1/rosters/{id}**;
  if (Ростер існує в `roster_db`?) then ([ні])
    :Повернути **404 Not Found** (`ErrorDto`);
  else ([так])
    :Повернути **200 OK** (`RosterResponseDto`: `status`, `_links`);
  endif
endif

|match-analytics-service|
if (Перевірка відповіді та статусу ростеру) then ([status == ARCHIVED])
  :Викинути `DomainException`
  (`MATCH_ALREADY_SUBMITTED`)
  → **409 Conflict** (`ErrorDto`);
  |Frontend SPA (Client)|
  :Рендер жовтої картки попередження
  (**409 Match Already Submitted**);
  stop
elseif ([DRAFT / 404 / 401 / 403]) then
  |match-analytics-service|
  :Викинути `DomainException`
  (`ROSTER_NOT_LOCKED` / `ROSTER_NOT_FOUND`)
  → **400 Bad Request** (`ErrorDto`);
  |Frontend SPA (Client)|
  :Рендер червоної картки помилки
  (**400 Bad Request**);
  stop
else ([status == LOCKED])
  |match-analytics-service|
  :Виклик `RankCalculatorClient.calculateRating()`
  **POST /internal/v1/calculate-rating**;
endif

|rank-calculator-service|
:Обробка **POST /internal/v1/calculate-rating**
Валідація статистики (`@Valid`, `deaths <= 24`)
та розрахунок через `RatingPolicy`;
:Повернути **200 OK**
(`RankCalculationResponse`: `deltaRR`, `tierStatus`);

|match-analytics-service|
:Створення та валідація доменного агрегату
`Match.record(...)`;
:Архівація ростеру перед транзакцією БД
**POST /api/v1/rosters/{id}/archive** (`Bearer <token>`);

|roster-service|
:Обробка **POST /api/v1/rosters/{id}/archive**
Перехід стану агрегату `LOCKED → ARCHIVED`;
if (Ростер уже в стані `ARCHIVED`?) then ([так: гонка запитів])
  :Повернути **409 Conflict** (`ErrorDto`);
else ([ні: успішно архівовано])
  :Повернути **204 No Content**;
endif

|match-analytics-service|
if (Результат архівації ростеру?) then ([409 Conflict])
  :Повернути **409 Conflict** (`ErrorDto`);
  |Frontend SPA (Client)|
  :Рендер жовтої картки
  (**409 Match Already Submitted**);
  stop
elseif ([Інша помилка]) then
  |match-analytics-service|
  :Повернути **400 Bad Request** (`ErrorDto`);
  |Frontend SPA (Client)|
  :Рендер червоної картки помилки
  (**400 Bad Request**);
  stop
else ([204 No Content])
  |match-analytics-service|
  :Збереження агрегату
  `MatchRepository.save(match)`;
endif

|analytics_db|
:Початок локальної ACID-транзакції
(`jdbi.useTransaction`);
:`INSERT INTO matches`
`(id, roster_id, map_name,`
`result, round_margin)`;
:`INSERT INTO match_players`
`(id, match_id, player_id, kills,`
`deaths, assists, combat_score,`
`delta_rr, tier_status)`;

if (Транзакція `COMMIT` успішна?) then ([ні: SQL Exception / збій БД])
  :`ROLLBACK` локальної транзакції;
  |match-analytics-service|
  :Компенсуюча дія Саги (`unarchiveRoster`)
  **POST /api/v1/rosters/{id}/unarchive** (`Bearer <token>`);
  |roster-service|
  :Обробка **POST /api/v1/rosters/{id}/unarchive**
  Відкат стану `ARCHIVED → DRAFT` (**204 No Content**);
  |match-analytics-service|
  :Викинути `MatchPersistenceException`
  → **500 Internal Server Error** (`ErrorDto`);
  |Frontend SPA (Client)|
  :Рендер червоної картки помилки
  (**500 Internal Server Error**);
  stop
else ([так: COMMIT])
  |match-analytics-service|
  :Повернути **200 OK**
  (`MatchSubmissionResponse`: `matchId`, `deltaRR`, `tierStatus`);
endif

|Frontend SPA (Client)|
:Валідація відповіді (`isValidMatchResult`)
та рендер зеленої картки результату (`+deltaRR`, `tierStatus`);
:HATEOAS Re-GET: `loadRoster()`
**GET /api/v1/rosters/{id}**;

|roster-service|
:Повернути **200 OK** (`status: ARCHIVED`, `_links.unarchive`);

|Frontend SPA (Client)|
:Оновити UI ростеру до фази **ARCHIVED PHASE**
та показати кнопку **UNARCHIVE ROSTER**;
stop

@enduml
```

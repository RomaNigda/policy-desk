# Policy Desk

Локальний RAG-сервіс для підтримки інтернет-магазину. Оператор вводить запитання клієнта й дату покупки. Сервіс знаходить редакцію правил, чинну на цю дату, і відповідає українською з дослівною цитатою.

**Стек** — Java 25, Spring Boot, Spring AI, PostgreSQL із pgvector та Ollama. `bge-m3` створює embeddings, а `qwen3:4b` формулює відповіді.

## Локальний запуск на Mac

Потрібні JDK 25, запущена Ollama та PostgreSQL із розширенням pgvector. Приклад нижче використовує PostgreSQL 18 на порту `5432`.

### 1. Підготуй PostgreSQL

Використовуй Homebrew для встановлення відсутніх пакетів і запуску PostgreSQL.

```bash
brew install postgresql@18 pgvector
brew services start postgresql@18
```

Під час першого запуску створи окремого користувача й базу. `createuser --pwprompt` попросить задати пароль, який далі використає застосунок. Команди нижче виконай від локального адміністратора PostgreSQL.

```bash
pg_bin="$(brew --prefix postgresql@18)/bin"
"$pg_bin/createuser" --pwprompt policy_desk
"$pg_bin/createdb" --owner=policy_desk policy_desk
"$pg_bin/psql" --dbname=policy_desk --command='CREATE EXTENSION IF NOT EXISTS vector'
```

### 2. Завантаж моделі

Відкрий Ollama. Якщо запускаєш її з термінала, виконай `ollama serve` в окремому вікні. Потім завантаж обидві моделі.

```bash
ollama pull bge-m3
ollama pull qwen3:4b
```

### 3. Імпортуй правила й запусти API

Виконай команди з кореня репозиторію в одному терміналі. На запит пароля введи пароль користувача `policy_desk`.

```bash
export POLICY_DESK_DB_URL=jdbc:postgresql://127.0.0.1:5432/policy_desk
printf 'Пароль PostgreSQL '
IFS= read -rs POLICY_DESK_DB_PASSWORD
printf '\n'
export POLICY_DESK_DB_PASSWORD

./mvnw -Dmaven.test.skip=true package
java -jar target/policy-desk-0.0.1-SNAPSHOT.jar \
  --spring.profiles.active=import --spring.main.web-application-type=none
java -jar target/policy-desk-0.0.1-SNAPSHOT.jar
```

Під час імпорту має з’явитися повідомлення `Imported 4 policy versions and 15 sections`. Якщо порт `8080` зайнятий, додай `--server.port=8081` до останньої команди та використовуй цей порт у запитах.

## Запуск через Docker Compose

Запусти Docker Desktop і виконай команду з кореня репозиторію.

```bash
docker compose up -d --build --wait
```

Compose підніме PostgreSQL із pgvector, Ollama та Spring Boot. Під час першого запуску він завантажить `bge-m3` і `qwen3:4b`, а застосунок імпортує правила перед запуском API. Коли команда завершиться, API буде доступний на `http://127.0.0.1:8080`. Використовуй запити з розділу [Демо](#демо).

Щоб зупинити стек і зберегти базу та моделі в Docker-томах, виконай команду нижче.

```bash
docker compose down
```

## Демо

Готовність API можна перевірити в іншому терміналі.

```bash
curl -fsS http://127.0.0.1:8080/actuator/health
```

Надішли однакове запитання для двох дат перед і після зміни правил.

```bash
curl -fsS --max-time 120 http://127.0.0.1:8080/ask \
  -H 'Content-Type: application/json' \
  -d '{"question":"Чи можна повернути фізичний товар через 20 днів після покупки?","purchaseDate":"2026-06-30"}'

curl -fsS --max-time 120 http://127.0.0.1:8080/ask \
  -H 'Content-Type: application/json' \
  -d '{"question":"Чи можна повернути фізичний товар через 20 днів після покупки?","purchaseDate":"2026-07-01"}'
```

Для `2026-06-30` очікуй відповідь про перевищення **14-денного** строку й цитату з `returns-v1.md`. Для `2026-07-01` очікуй відповідь, що 20 днів вкладаються в **30-денний** строк, і цитату з `returns-v2.md`.

Наступне питання перевіряє випадок, коли API повертає `INSUFFICIENT_EVIDENCE` і порожній масив `sources`.

```bash
curl -fsS --max-time 120 http://127.0.0.1:8080/ask \
  -H 'Content-Type: application/json' \
  -d '{"question":"Чи можна використати два промокоди в одному замовленні?","purchaseDate":"2026-07-15"}'
```

Відповідь API містить `status`, `answer` і `sources`. Кожне джерело має назву документа, розділ та оригінальну цитату.

## Як працює пошук

Профіль `import` читає [маніфест](src/main/resources/policies/manifest.json), ділить Markdown за заголовками й записує текст та вектори в PostgreSQL. Повторний імпорт оновлює ті самі записи.

Під час `POST /ask` модель `bge-m3` створює вектор питання. SQL спочатку відбирає редакції за датою покупки, а pgvector ранжує їхні розділи за косинусною відстанню. До трьох уривків передаються `qwen3:4b`. Java перевіряє посилання, які повернула модель, і додає цитати з відібраних записів.

## Тести й оцінка

Окремі тести імпорту та REST-контролера можна запустити з JDK.

```bash
./mvnw -Dtest=AskControllerTests,PolicyImporterTests test
```

Повний набір із 13 автоматичних тестів включає інтеграцію з PostgreSQL через Testcontainers. Для цих двох команд потрібен Docker, а для оцінки також потрібна запущена локальна Ollama з обома моделями.

```bash
./mvnw verify
./mvnw -Dpolicy.eval.live=true -Dtest=PolicyDeskEvaluationTests test
```

Результати прогону на [10 контрольних сценаріях](eval/cases.json).

| Перевірка | Результат |
| --- | --- |
| Очікуване джерело потрапило в топ-3 пошуку | 7 із 7 |
| Відповідь містила очікуваний факт і точну цитату | 7 із 7 |
| Сервіс повідомив про брак даних для питання поза правилами | 3 із 3 |

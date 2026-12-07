# HealthMeal

공공 식품 데이터로 계산하는 맞춤형 레시피 영양 조절 서비스 (Spring Boot + Thymeleaf + MySQL).

- 처음 실행: [빠른 시작](#빠른-시작) · 코드가 어떻게 연결되는지: [코드 연결 구조](#코드-연결-구조) · 수업 자료(3~14장)와 대응: [docs/course-alignment.md](docs/course-alignment.md) · 파일마다 한 줄 설명·합칠 수 있는 파일 제안: [docs/code-files.md](docs/code-files.md) · 남은 일 우선순위: [docs/next-steps.md](docs/next-steps.md)

## 주요 기능

| 기능 | 내용 | 회원 |
| --- | --- | --- |
| 레시피 영양 계산 | 공공 레시피 1,156개의 재료를 국가표준식품성분 식품과 연결해 영양소 9종 계산 (미확인 재료는 하한값 표시) | 누구나 |
| 감량·대체 | 목표(저나트륨·저칼로리·저당·저포화지방·고식이섬유·고단백)에 맞는 감량, 대체(규칙 43개), 같은 식품 다른 부위, 대체+감량, 묶음 제안과 전후 비교·1일 기준치 대비 | 누구나 (저장은 회원) |
| 식사 조합 추천 | 편의점·외식(메뉴)·직접 조리 상황별로 한 끼 기준에 맞는 조합, 적합도 점수·추천 이유·결과 상태 | 누구나 (저장은 회원) |
| 즐겨찾기 | 레시피 상세 이름 옆 ☆/★, 마이페이지 목록, REST API | 회원 |
| 개인 레시피 | 재료를 적으면 같은 방식으로 분석·계산, 본인만 보기 | 회원 |
| 프로필·개인 목표 | 에너지필요추정량, 검진 판정 → 하루 목표(주목표 + 보조), 직접 수정 | 회원 |
| 건강검진 | PDF 수치 추출(규칙, 백그라운드), 사진·스캔본은 동의 후 Gemini 판독(백그라운드, 최대 5분), 판정·목표 추천, 수치 암호화 저장 | 회원 |
| 영양 퀴즈 게임 | 브라우저에서 실행되는 게임: 두 메뉴 중 나트륨·당류·열량 등이 더 많은(적은) 쪽 맞히기. 난이도·시간 제한·목숨·콤보 점수·최고 기록·오답 복습. PDF 수치 읽기·AI 판독을 기다리는 화면에서도 플레이 | 누구나 |
| 다국어 | 한국어 / English 전환 (화면 문구 전부, 서버 문장, 데이터 이름은 번역 파일) | 누구나 |
| 데이터 구성 | 공공 API·표준데이터 수집 → 파싱·매칭 → AI 교차검토·번역 → DB 적재 (`importData`) | 관리자 |

## 빠른 시작

### 1. 준비물

| 필요한 것 | 버전 | 비고 |
| --- | --- | --- |
| JDK | **26** | `build.gradle`의 toolchain이 26. `java -version`으로 확인 |
| MySQL | 8.x | 앱 실행용. 테스트는 H2(인메모리)라 필요 없음 |
| Git | | 데이터 원본(`HealthMeal/data/raw`, 약 90MB)이 저장소에 들어 있어 **공공 API 키 없이** 실행 가능 |

### 2. 받기와 DB 만들기

```bash
git clone https://github.com/wijiseung04-blip/HealthMeal.git
cd HealthMeal/HealthMeal
```

```sql
CREATE DATABASE healthmeal DEFAULT CHARACTER SET utf8mb4;
```

테이블은 앱이 처음 실행될 때 자동으로 만든다(`ddl-auto=update`).

### 3. 환경변수 설정

`HealthMeal/.env.example`을 `HealthMeal/.env`로 복사해 값을 채운다. **`.env`는 커밋되지 않는다**(`.gitignore`). 키·비밀번호를 예시 파일이나 코드에 넣지 말 것.

```bash
cp .env.example .env
```

| 환경변수 | 필수 | 기본값 | 설명 |
| --- | --- | --- | --- |
| `DB_URL` | | `jdbc:mysql://localhost:3306/healthmeal?...` | MySQL 주소 |
| `DB_USERNAME` | | `root` | |
| `DB_PASSWORD` | **필수** | (없음) | MySQL 비밀번호 |
| `HEALTH_DATA_KEY` | 운영 필수 | 개발용 공개 키 | 검진 수치 암호화 키(32바이트 Base64). 저장소에 공개된 기본 키는 개발용이므로 실제 데이터에는 반드시 새로 만든다. **한 번 정한 뒤 바꾸면 저장된 검진 수치를 읽을 수 없다** |
| `UPLOAD_DIR` | | `uploads` | 검진 파일 저장 폴더 (웹 공개 폴더 밖) |
| `GEMINI_API_KEY` | 선택 | (없음) | 검진표 사진 AI 판독·`ai-review`. 없으면 직접 입력으로 대체. [Google AI Studio](https://aistudio.google.com/apikey) 무료 등급 (결제 연결 불필요) |
| `GEMINI_MODEL` | 선택 | `gemini-4-hydrogen` | 판독이 느리거나 하루 한도(무료 약 20회)가 부족하면 다른 모델로 |
| `GEMINI_TRANSLATE_BATCH` | 선택 | `250` | `ai-translate`가 한 번에 보내는 이름 수 |
| `FOODSAFETY_API_KEY`, `DATA_GO_KR_API_KEY` | 선택 | (없음) | 공공 API 원본을 **다시 받을 때만** (`collect`). 아래 "데이터 수집" 참고 |

`HEALTH_DATA_KEY` 만들기:

```bash
openssl rand -base64 32
```

```powershell
$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

환경변수를 넣는 방법은 셋 중 하나 (위에 있을수록 우선):

1. **운영체제 환경변수**: 터미널에서 `export DB_PASSWORD=...`(macOS·Linux) / `$env:DB_PASSWORD="..."`(PowerShell)
2. **IDE 실행 설정**: 이클립스 `Run Configurations → Environment`, IntelliJ `Run/Debug Configurations → Environment variables`
3. **`.env` 파일**: 앱(`bootRun`)과 `load-*` 명령이 실행 폴더(`HealthMeal/`)의 `.env`를 자동으로 읽는다
   - 형식은 `KEY=VALUE` 한 줄씩. 값을 비워 둘 항목은 줄을 지우거나 `#`으로 주석 처리 (특히 `HEALTH_DATA_KEY=`처럼 빈 값은 오류)
   - Windows 경로의 `\`는 `\\`로 적는다 (예: `UPLOAD_DIR=C:\\healthmeal\\uploads`)
   - `collect`·`ai-review`는 `.env`를 읽지 않으므로 1번이나 2번으로 설정

### 4. 데이터 적재 (처음 한 번)

저장소에 들어 있는 원본·매핑 파일로 DB를 채운다. 순서대로 실행 (식품 → 레시피 → 식사 조합 후보, 합쳐 몇 분).

```bash
./gradlew importData --args="load-foods"
```

```bash
./gradlew importData --args="load-recipes"
```

```bash
./gradlew importData --args="load-meals"
```

Windows는 `./gradlew` 대신 `gradlew.bat`. 이클립스에서는 `com.springboot.pipeline.ImportData`를 Java Application으로 실행하고 `Arguments`에 `load-foods` 등을 넣는다(환경변수는 같은 설정의 `Environment` 탭).

데이터 파일(`data/mapping`, `data/raw`)을 Pull로 새로 받았으면 해당 단계를 다시 실행한다. 다시 실행해도 회원·개인 레시피·저장 기록은 지워지지 않는다.

### 5. 실행

```bash
./gradlew bootRun
```

→ http://localhost:8080/HealthMeal . 회원가입(아이디·비밀번호) 후 마이페이지에서 프로필·검진 결과를 넣으면 개인 목표가 만들어진다.
이클립스·IntelliJ에서는 `com.springboot.HealthMealApplication`을 실행한다.

### 테스트

```bash
./gradlew test
```

H2 인메모리 DB를 쓰므로 MySQL·환경변수 없이 실행된다(실제 원본 전체를 적재해 확인하므로 몇 분 걸림, 메모리 2GB).

### 자주 막히는 곳

| 증상 | 원인·해결 |
| --- | --- |
| `Access denied for user 'root'` | `DB_PASSWORD`가 설정되지 않음 → 3단계 |
| `Unknown database 'healthmeal'` | 2단계의 `CREATE DATABASE` |
| 레시피·식사 조합 화면이 비어 있음 | 4단계 적재를 안 함 |
| `HEALTH_DATA_KEY는 32바이트(Base64)여야` | `.env`에 빈 값(`HEALTH_DATA_KEY=`)이 있거나 키 형식이 틀림 |
| 이클립스에서 바뀐 코드가 반영 안 됨 | Pull → 프로젝트 우클릭 `Gradle → Refresh Gradle Project` → `Project → Clean` |
| 검진표 사진 판독 버튼이 없음 | `GEMINI_API_KEY` 미설정 (직접 입력은 가능) |

## 회원

- 아이디(영문 소문자·숫자·`_` 4~20자) + 비밀번호(8~64자)로 가입·로그인. 이메일은 받지 않는다
- 입력 검사: 형식은 Bean Validation, 중복 아이디는 사용자 정의 애너테이션 `@UniqueUsername`, 비밀번호 확인은 `PasswordConfirmValidator`(`@InitBinder`로 등록). 오류 문구는 메시지 리소스(한국어/영어)
- 폼은 `@InitBinder setAllowedFields`로 화면 입력 항목만 받는다. 로그아웃하면 로그인 화면에 안내(`/login?logout`)
- 마이페이지 맨 위에 저장된 프로필(나이·성별·키·몸무게·활동량, 하루 필요 열량)을 보여 준다
- 이메일 방식에서 바꾼 기존 DB는 회원 데이터를 비우고 `email` 열을 지운 뒤 앱을 시작한다 (아래 SQL)

```sql
SET FOREIGN_KEY_CHECKS = 0;
TRUNCATE checkup_values; TRUNCATE health_checkups; TRUNCATE checkup_files; TRUNCATE user_substitutions; TRUNCATE users;
SET FOREIGN_KEY_CHECKS = 1;
ALTER TABLE users DROP COLUMN email;
```

## 데이터 수집 (별도 프로그램)

공공 API 원본 응답을 `HealthMeal/data/raw/`에 그대로 저장한다. 키는 환경변수로만 받는다.

| 환경변수 | 발급처 | 비고 |
| --- | --- | --- |
| `FOODSAFETY_API_KEY` | 식품안전나라 (COOKRCP01) | |
| `DATA_GO_KR_API_KEY` | 공공데이터포털 (국가표준식품성분) | **Decoding 키** |

```bash
./gradlew importData --args="collect"          # 레시피 + 식품 전체
./gradlew importData --args="collect recipes"  # 레시피만
./gradlew importData --args="collect foods"    # 식품만
```

이미 받은 파일은 건너뛰므로 중간에 끊겨도 다시 실행하면 이어서 받는다.

### 보충 식품: 수산물 표준데이터 (파일)

국가표준식품성분 API에 없는 수산물(다시마·바지락·주꾸미·홍합·생 전복 등)을 보충한다.

- 원본: [전국통합식품영양성분정보(원재료성식품) 표준데이터](https://www.data.go.kr/data/15100065/standard.do) CSV를 받은 그대로 `data/raw/food-integrated/raw-foods.csv`에 둔다 (CP949, 키 불필요)
- 3,704행 중 **국립수산과학원(표준수산물성분표)·식약처 수산물 1,826행만** 쓴다. 농진청 행은 API와 겹쳐 뺀다
- 지역·월별 표본은 식품별 대표값 하나로 (대표·평균 > 대표 > 평균) → 1,055개
- 식품명은 "참다시마(다시마), 말린것" 형식. 종 이름이 대표명으로 끝나면 대표명을 별칭으로 붙여 레시피의 "다시마"가 찾는다
- 영양소 열은 API 이름으로 맞춘다(포화지방산 → 총 포화 지방산 등). 빈 값은 0이 아니라 미측정, `수집` 값은 추정값으로 저장
- 매칭은 **국가표준에서 후보를 못 찾았을 때만** 보충 식품을 쓴다(기존 매칭은 그대로). 상세 화면에 "(수산물 표준데이터)"로 출처 표시
- `load-foods`가 두 출처를 함께 적재하고 `data_versions`에 출처별로 남긴다

## 재료 파싱과 통계

```bash
./gradlew importData --args="stats"
```

| 결과 파일 | 내용 |
| --- | --- |
| `data/parsed/recipe-ingredients.csv` | 레시피 재료 13,138개의 파싱 결과 (소제목, 재료명, 수량, 단위, g, 상태) |
| `data/report/ingredient-stats.md` | 상태별 비율, 단위 빈도, 환산 필요 재료×단위 순위, 재료명 순위 |
| `data/goldset/` | 30개 레시피 정답셋 (사람 확인 완료: `recipe-ingredients-gold.csv`) |

정답셋 대비 파싱 정확도: `./gradlew importData --args="goldset"` → `data/report/goldset-accuracy.md`

## 식품 매칭·단위 환산

```bash
./gradlew importData --args="match"
```

| 결과 파일 | 내용 |
| --- | --- |
| `data/mapping/ingredient-mappings.csv` | 재료명 1,696종 → 식품 코드, 등급(EXACT/MANUAL_CONFIRMED/SIMILAR/UNMATCHED), 후보 |
| `data/mapping/unit-conversions.csv` | 재료×단위 → 1단위당 g. 원문 병기("달걀 50g(1개)")의 중앙값. 부피 단위(ml·작은술 5ml·큰술 15ml·컵 200ml)는 재료별 g/ml 하나로 표본을 합침 |
| `data/mapping/unit-conversions-manual.csv` | **사람이 확인하는 개당 중량** (레몬 1개 등). `confirmed`가 `O`인 행만 쓰고, 원문 도출값이 있으면 그것이 우선 |
| `data/mapping/ingredient-mappings-manual.csv` | **사람이 고치는 파일.** 재료명·식품코드를 적고 `confirmed`에 `O`를 넣으면 MANUAL_CONFIRMED |
| `data/parsed/foods.csv` | 식품 2,765개 요약 (주요 영양소) |
| `data/report/matching-stats.md` | 등급 분포, 계산 가능 범위, 미매칭·추정 매칭 상위 목록 |

`ingredient-mappings-manual.csv`의 `Claude 제안` 행은 확인 전이라 SIMILAR로 취급된다. 맞으면 `confirmed`에 `O`, 틀리면 `food_code`를 고친 뒤 `O`.
`unit-conversions-manual.csv`는 숫자가 영양 합계에 바로 곱해지므로 확인(`O`) 전에는 쓰지 않는다.

매칭 규칙 (위에서부터 먼저 맞는 것):
1. 수동 지정 → 2. 물·육수(영양 0) → 3. 식품명 그대로 → 4. 동의어(쇠고기→소고기, 요거트→요구르트, 노른자→난황, 녹말→전분 등)·조리 상태·색 표기를 정리한 대표명·세부명
5. 대표명 + 세부 부위("돼지등심" → 돼지고기, 등심 / "닭다리살" → 닭고기, 다리) — 나머지가 세부명과 정확히 같을 때만 → 6. 가루 표기 → 7. 끝말("칵테일새우" → 새우)
- 건·말린·마른 재료와 가루는 말린 식품(또는 가루)으로만 매칭한다. 없으면 생것으로 대신하지 않는다("건포도"처럼 그 자체가 식품명이면 그대로).
- 젓갈·튀김·과자 형태밖에 없으면 재료명에 그 표기가 없는 한 매칭하지 않는다(낙지 ≠ 낙지 양념젓갈).
- 같은 식품으로 매칭된 재료명끼리 밀도를 나눠 쓴다("저염 간장 2큰술" → 간장의 g/ml). 개·장 등 개수 단위는 크기마다 달라 나누지 않는다.

커버리지 변화 (모든 재료가 계산되는 레시피): 23.3% → 34.0%(매칭·환산 규칙) → 39.3%(수산물 보충) → 42.6%(AI 교차검토·사람 결정 반영).
남은 큰 원인: "소금·후추 약간"(사용량 표기 없음, 일부러 미확인으로 둠), 개당 중량 미확인(레몬·대추 등, `unit-conversions-manual.csv` 확인 대기).

## 다국어 (한국어 / English)

헤더의 **한국어 | English** 또는 주소에 `?lang=en`. 선택은 세션에 저장된다(`config/MessageConfig`, 기본 한국어).

| 대상 | 방식 | 위치 |
| --- | --- | --- |
| 화면 고정 문구 (제목·버튼·표 머리글·안내) | 메시지 리소스 `#{키}` | `resources/messages/messages.properties`(기본·한국어), `messages_en.properties` |
| 입력 오류 메시지 | 제약 애너테이션 `message="{키}"` | 같은 파일 (`config/ValidationConfig`) |
| 서버가 계산하며 만든 문장 (추천 이유, 목표 근거, 검진 판정, 감량·대체 설명, 알림) | 문장 틀 `{0}`에 숫자·이름을 끼워 번역 `${@tr.t(...)}` | `resources/messages/sentences_en.txt` (`i18n/Translator`) |
| 공공 데이터 이름 (영양소·분류·조리법·단위) | 직접 만든 사전 `${@tr.d(...)}` | `resources/messages/data_en.csv` |
| 레시피·재료·식품·식사 후보 이름, 조리 순서·저염 팁 | **Gemini 일괄 번역** (공개 데이터만) | `data/mapping/translations-en.csv` ← `ai-translate` |
| 제조사, 개인 레시피 | 번역하지 않음 (원문 표시) | |

이름 번역 만들기 (PC에서, `GEMINI_API_KEY` 필요, 무료 한도로 끊기면 다시 실행하면 이어서):

```bash
./gradlew importData --args="ai-translate"
```

종류별로 나눠 실행할 수도 있다: `ai-translate recipe` / `ingredient` / `meal` / `food` / `step`(조리 순서) / `tip`(저염 팁). 답이 길어 끊기거나 서버가 혼잡하면 묶음을 줄여 이어서 하고, 계속 안 되면 저장한 채로 멈춘다.
영어 화면에서 식사 조합의 제외 식품은 영어 낱말(`shrimp`)로도 적을 수 있다: 영어 이름 번역에 그 낱말이 들어간 품목을 뺀다.
무료 등급은 모델에 따라 **하루 요청 수가 20회** 정도로 적다. 그래서 한 번에 이름 250개씩 보내고(`GEMINI_TRANSLATE_BATCH`로 조절), 하루 한도에 걸리면 기다리지 않고 바로 멈춘다(그때까지 번역은 저장됨). 다음 날 다시 실행하거나, 하루 한도가 큰 모델을 `GEMINI_MODEL`로 지정한다(모델별 한도: AI Studio의 Rate limit 화면). 앱을 다시 시작하면 영어 화면에 쓰인다. 번역이 없는 이름은 한국어 원문으로 보인다.
현재 커밋된 번역(`translations-en.csv`): 레시피 1,149 · 재료 1,693 · 식사 후보 4,476 · 식품 3,760. 조리 순서(`step`)·저염 팁(`tip`)은 하루 한도 때문에 나눠 실행 중이며, 없는 문장은 한국어로 보인다.
`EnglishPagesTest`가 주요 화면 24개를 영어로 그려 한국어 화면 문구가 남지 않았는지, 모든 POST 폼에 CSRF 토큰이 있는지(없으면 저장 시 403) 확인한다.

## AI 교차검토 (Gemini 무료 등급)

Claude가 만든 확인 대기 제안(식품 연결·대체 규칙·개당 중량)을 Gemini에게 **독립적으로** 물어 비교한다.

```bash
./gradlew importData --args="ai-review"   # 환경변수 GEMINI_API_KEY 필요 (선택: GEMINI_MODEL, 기본 gemini-4-hydrogen)
```

| 항목 | Gemini에게 묻는 방식 | 일치 기준 |
| --- | --- | --- |
| 식품 연결 | 제안 식품과 비슷한 후보 최대 12개를 코드순으로 보여 주고 고르게 함 (제안이 무엇인지 알려 주지 않음, 없으면 NONE) | 같은 식품코드 |
| 대체 규칙 | 가정 요리에서 쓸 만한 대체인지 | ok = true |
| 개당 중량 | 우리 숫자를 지운 설명만 주고 g을 직접 추정 | ±20% 이내 |

- 일치하면 해당 CSV의 `confirmed`를 `AI`로 바꿔 사용한다. 사람 확인 `O`는 건드리지 않는다
- 사람이 보류한 대체 규칙은 `confirmed`에 `X` → 추천·검수 대기 목록·AI 재검토에서 모두 빠진다
- 첫 실행 결과: 105건 중 96건 일치, 불일치 9건은 사람이 결정(식품 5건 Claude 제안 유지, 대체 규칙 2건 보류, 대파 100g·대하 35g)
- 화면 표시: AI로 정한 개당 중량은 "(AI 추정 중량)", AI로 통과한 대체 규칙은 주의 문구에 "AI 교차검토 규칙(사람 확인 전)"
- 불일치 목록: `data/report/ai-review.md` (사람이 확인할 것), 전체 결과 `data/review/ai-review.csv`
- 응답은 `data/review/raw/`에 저장해 다시 실행해도 같은 질문은 API를 부르지 않는다
- 보내는 데이터는 공개 데이터(식품명·재료명)뿐이다. 회원·검진 데이터는 보내지 않는다 (검진표 사진 판독은 아래 별도 기능, 회원 동의 시에만)
- 역할 판단 표본(`ingredient-roles-check.csv`)은 정확도 측정용 정답지라 AI로 채우지 않는다

## 식품 DB 적재

```bash
./gradlew importData --args="load-foods"
```

MySQL의 `foods`, `nutrition_definitions`, `food_nutrients`, `data_versions`에 넣는다(웹 서버는 띄우지 않음). 다시 실행하면 기존 식품 데이터를 지우고 새로 넣는다. 영양소 값의 `-`(미측정)은 NULL, `Tr`은 0(TRACE), 괄호 값은 추정값(ESTIMATED)으로 구분해 저장한다.

## 레시피 DB 적재와 영양 계산

```bash
./gradlew importData --args="load-recipes"     # load-foods 다음에 실행
./gradlew importData --args="nutrition-check"  # DB 없이 전체 레시피 계산 커버리지 확인
```

- `load-recipes`: `recipes`, `recipe_steps`, `recipe_ingredients`(원문·파싱·확정 중량·매칭 식품)에 적재
- 영양 계산 엔진 `nutrition/NutritionEngine`: 재료 영양소량 = 100g당 값 × 사용량(g) / 100
  - 미측정 값은 0으로 메우지 않고 영양소별 커버리지(COMPLETE / PARTIAL / NONE)로 표시
  - 사용량·식품을 모르는 재료는 미확인 목록으로 분리, 이때 합계는 하한값
  - 대체 전후 비교: 미확인 재료가 있으면 변화율은 상한값(UPPER_BOUND), 대체 전 합계 0이면 변화량만
- API: `GET /api/recipes/{id}/nutrition` (비회원 조회 가능)
- 화면: `/recipes` 검색(이름·음식 종류, 12개씩), `/recipes/{id}` 상세(영양 합계·계산 범위, 재료별 중량·연결 식품·에너지·나트륨, 조리 순서, 저염 팁)
- 결과 파일: `data/parsed/recipe-nutrition.csv`, `data/report/nutrition-coverage.md`

## 식재료 감량·대체

레시피 상세에서 영양 목표(저나트륨·저칼로리·고단백)를 고르면 `/recipes/{id}/adjust`에서 후보와 전후 비교를 본다. API: `GET /api/recipes/{id}/substitutions?goal=LOW_SODIUM`

| 종류 | 대상 | 추천 조건 |
| --- | --- | --- |
| 감량 20·30·50% | 조미료류(간장·소금·된장 등) | 자동 승인 |
| 감량 20·30% | 유지류·당류 중 조리 순서로 볶음·부침용 기름, 맛 내기(양념·소스·드레싱)로 판단된 것 | 판단 근거(조리 순서 문장)를 함께 표시 |
| 감량 안 함 | 유지류·당류 중 튀김 기름, 반죽·머랭 등 구조 | 줄이면 조리가 달라져 안내만 |
| 검수 대기 | 유지류·당류 중 조리 순서에서 역할을 찾지 못한 것 | |
| 대체 | `data/mapping/substitute-pool.csv`의 규칙 | `confirmed`가 `O`인 규칙만. 기본 1:1 중량, 허용 비율 범위 안 |

- 모든 후보를 계산 엔진으로 다시 계산해, 목표 영양소를 실제로 목표 방향으로 바꾸는 것만 남긴다.
- 판정: 모든 재료 확인 + 10% 이상 → 목표 달성 / 10% 미만(상한값이 10% 미만 포함) → 미달 / 미확인 재료로 상한값만 있음 → 판정 보류
- 대체 규칙을 확인했으면 `confirmed`에 `O`를 넣고 `load-recipes`를 다시 실행한다.

### 기능적 식재료 대체 (조리 역할 + 영양성분)

- **재료별 조리 역할**: 식품군과 조리 순서로 정한다 — 주 단백질, 탄수화물 베이스, 결착·농도(소량 전분), 유제품, 채소·과일, 양념, 고소한 맛·토핑, 기름·설탕은 아래 규칙. 조절 화면의 "재료별 조리 역할 보기"
- **재료 역할 2축 저장** (`ingredient_analysis` 테이블, `nutrition/IngredientAnalysis`, 규칙·AI 미사용): 재료 한 줄마다
  - 조리 역할: 풍미·유화·점도·결착·수분 공급·구조 형성·염분·조미·조리 매체·주재료·기타 (식품군 + 조리 순서 문장의 단서, 근거 문장 저장)
  - 영양 역할: 나트륨 공급(100g당 1,000mg 이상)·지방(50g 이상)·단백질(열량 중 30% 이상)·탄수화물(20g 이상)·식이섬유
  - `load-recipes` 때 공공 레시피 전체를, 개인 레시피는 저장·수정할 때마다 다시 기록. 조절 화면 "재료별 조리 역할 보기"에 표시
- **대체 규칙 53개** (`substitute-pool.csv`, `culinary_role` 칸에 유지해야 할 조리 역할을 `COOKING_MEDIUM|FLAVOR`처럼 적음)
  - 규칙은 레시피에서 그 재료의 조리 역할이 규칙의 역할에 들어갈 때만 적용 — 볶음용 버터 → 올리브유는 되지만 반죽의 버터(구조 형성)는 안내만
  - 고체 지방 → 식물성 기름, 꿀·물엿 → 올리고당, 가공육 → 닭가슴살·안심, 라면 → 쌀·메밀국수, 재래 장류 → 개량 장류, 가당 유제품 → 플레인 등
  - 새 규칙 41개는 Claude 제안 → `ai-review`로 Gemini 교차검토: 33개 일치(`AI`, 추천에 사용), 8개 불일치는 사람이 모두 보류(`X`)
    — 생크림→두유, 베이컨→닭가슴살·안심, 용기라면→쌀국수, 케첩→토마토 페이스트, 사이다→탄산수, 어묵→두부, 크림 소스→토마토 소스
  - 현재 53개 중 추천에 쓰는 규칙 43개, 보류 10개
- **대체 + 감량 (COMBINED)**: 확인된 대체 규칙이 염분·조미·풍미·조리 매체 역할이면 대체한 뒤 20%·30% 줄인 후보도 낸다
  (예: 버터 20g → 올리브유 14g — 올리브유는 1g당 열량이 더 높아 1:1 대체로는 줄지 않음)
- **같은 식품의 다른 부위·형태** (자동, 식품 DB에서): 식품명 구간 수가 같고 딱 한 구간만 다르며 조리 상태가 같은 것
  - 고기는 부위·등급(삼겹살→안심, 한우 1++→3등급), 곡류는 더 거친 곡물(백미→현미·칠분도미), 유제품은 저지방·저당만
  - 내장·가공 형태, 여러 부위를 섞은 일반 항목(살코기·전체)·품종·원산지, 괄호만 다른 같은 부위는 제외
  - 레시피 목표 영양소 합계가 1% 이상, 그 재료 자체가 10% 이상 달라질 때만, 재료마다 2개까지
- **묶음 제안**: 하나로 목표(10%)에 못 미치면 재료마다 가장 좋은 후보를 개선 폭 순으로 2~3개 더해 목표에 닿게. 다른 영양소를 나쁘게 하는 후보는 넣지 않는다
- **맛·식감 영향**: 감량 20% 낮음 / 30% 보통 / 50% 큼, 부위·곡물 바꾸기 보통(유제품 낮음), 주의 문구가 있는 대체 규칙 보통, 묶음은 구성 중 가장 큰 것
- **전후 비교**: 주요 영양소 9종의 변화와 식약처 1일 영양성분 기준치 대비(전→후), 목표가 아닌 영양소가 10% 넘게 나빠지면(당류·나트륨·지방 증가, 단백질·식이섬유 감소) 경고

### 기름·설탕류 역할 판단 (규칙, AI 미사용)

`nutrition/IngredientRoleClassifier`: 조리 순서에서 재료가 나오는 문장을 찾아 단서 단어로 역할을 정한다.

1. 줄이면 안 되는 쪽 먼저: 이름에 "튀김", 또는 재료가 나온 절에 튀김·반죽·머랭·오븐·박력분·이스트 등 → 튀김 기름 / 구조
   (단, 재료 바로 뒤가 "두르고·볶아"면 팬 기름이므로 같은 문장의 반죽은 무시: "기름을 두르고 반죽을 부어")
2. 재료 바로 뒤 → 재료부터 문장 끝 → 문장 전체 순으로, 가장 먼저 나오는 단서: 두르·볶·부치·굽 → 볶음·부침용 / 양념·소스·무치·졸이·뿌리 → 맛 내기
3. 설탕류는 볶음·튀김 문장에 있어도 맛 내기 (튀김 소스, 볶다가 설탕)
4. 단서가 없거나 재료가 조리 순서에 나오지 않으면 판단하지 않음 (검수 대기)

```bash
./gradlew importData --args="roles"   # data/report/ingredient-roles.md, 확인용 표본 data/goldset/ingredient-roles-check.csv
```

- 유지류·당류 1,278개 중 76.4% 판단, 67.0%가 감량 후보
- 표본 100건의 `correct` 열에 맞으면 O, 틀리면 X를 적고 다시 실행하면 정확도와 틀린 사례를 리포트에 쓴다

### 맞춤 레시피 저장 (회원)

- 비교 화면의 "내 맞춤 레시피로 저장"(`POST /recipes/{id}/adjust/save`) → `user_substitutions` 테이블에 저장, 마이페이지에서 목록·다시 보기·CSV·삭제
- 저장 시점의 전후 값·판정을 함께 남긴다. 같은 레시피·목표·후보를 다시 저장하면 새 줄 대신 저장 시각만 갱신
- 레시피는 원본 번호(`RCP_SEQ`)로 기억해, `load-recipes`를 다시 실행해 id가 바뀌어도 이력이 레시피를 찾아간다
- 삭제는 본인 것만 가능

## 개인 영양 목표 (회원)

마이페이지 → 프로필(`/mypage/profile`), 내 영양 목표(`/mypage/goals`). 서비스 추천용 참고 기준이며 의료 기준이 아니다.

- **하루 기준** (2020 한국인 영양소 섭취기준, 2025 개정판과 대조 필요): 열량 = 성인 에너지필요추정량(나이·성별·키·몸무게·활동계수), 단백질 체중×0.91g, 나트륨 2,300mg, 탄수화물 열량의 55~65%, 당류 20% 이하, 포화지방 7% 미만
  - 프로필이 다 있어야 열량과 열량 비율 기준을 계산한다 (없으면 만들지 않음)
- **검진 → 목표** (`goal/GoalRules`, 저장: `nutrition_goal_items`): 우선순위 순으로 주목표 1개 + 보조 목표, 형태는 상한(MAX)·하한(MIN)·범위(RANGE)

| 검진 판정 | 목표 (하루) |
| --- | --- |
| 혈압 경계 이상 | 나트륨 ≤ 2,000mg |
| 비만(BMI·허리둘레) | 열량 ≤ 필요량 − 500kcal(남 1,500·여 1,200 하한), 단백질 ≥ 체중×1g(신장 이상이면 제외) |
| 중성지방 | 열량 ≤ 필요량, 당류 ≤ 열량의 10% |
| 공복혈당 ≥ 100 또는 당화혈색소 ≥ 5.7% (당뇨병 전단계 이상) | 당류 ≤ 열량의 10%, 탄수화물 열량의 50~60% — 프로필이 없으면 2,000kcal 기준(당류 50g, 탄수화물 250~300g). 목표 프리셋 **저당(LOW_SUGAR)** |
| LDL·총콜레스테롤 경계 이상 | 포화지방 < 열량의 7% (프로필이 없으면 2,000kcal 기준 16g). 목표 프리셋 **저포화지방(LOW_SAT_FAT)** |
| 혈당 또는 콜레스테롤 이상 | 식이섬유 ≥ 남 30g·여 20g·모름 25g (2020 섭취기준 충분섭취량). 목표 프리셋 **고식이섬유(HIGH_FIBER)** |

- 저포화지방·고식이섬유 목표: 식사 조합은 한 끼 포화지방 5g 이하·식이섬유 8g 이상(개인 목표가 있으면 하루 ÷ 3), 그 목표를 고르거나 개인 목표에 있을 때만 확인.
  포화지방·식이섬유는 편의점·외식은 표준데이터 값(식이섬유는 거의 비어 있어 정보 부족으로 표시), 직접 조리는 우리 계산 엔진 값을 1인분으로 나눠 쓴다 (`load-meals` 다시 실행 필요)
- 저당 목표: 식사 조합은 한 끼 당류 15g 이하를 주목표로 보고 당류가 적은 품목부터, 레시피 조절은 당류를 줄이는 감량·대체 후보
- 당화혈색소(HbA1c)는 결과표에 있으면 PDF 추출·AI 판독·직접 입력 모두 받는다 (6.5% 이상 의료기관 상담 권고)
- 검진을 저장하거나 프로필을 바꾸면 목표를 다시 만든다. 회원이 직접 정하거나 고친 목표(USER)는 덮어쓰지 않는다
- 쓰이는 곳: 식사 조합(하루 목표 ÷ 3을 한 끼 기준으로, 주목표가 기본 목표), 감량·대체(목표 없이 들어오면 주목표)

## 맞춤형 식사 조합 추천

`/meals` (비회원 가능). 상황(편의점·간편식 / 외식 / 직접 조리)과 영양 목표를 고르면 한 끼 기준 안에 들어오는 조합을 보여 준다. 회원은 최근 건강검진의 성별·추천 목표가 기본값.

```bash
./gradlew importData --args="load-meals"   # data/raw/meals/의 표준데이터 CSV + 공공 레시피 → meal_items
```

| 상황 | 데이터 | 한 끼 구성 |
| --- | --- | --- |
| 편의점·간편식 | [가공식품 표준데이터](https://www.data.go.kr/data/15100066/standard.do)의 즉석식품(김밥·도시락·샌드위치·버거·죽 등)·샐러드·달걀·음료(ml), 1회분 포장 중량 | 주식 (+곁들임) (+음료) |
| 외식 (메뉴 추천) | [음식 표준데이터](https://www.data.go.kr/catalog/15100070/standard.json)의 외식(분석·재료량 기반) 메뉴, 1인분 중량 | 한 그릇 메뉴 / 국·찌개 + 공기밥 (기본 반찬은 계산 제외) |
| 직접 조리 | 공공 레시피의 식약처 1인분 영양정보(검증 통과분), 레시피 상세로 연결 | 한 그릇 (+반찬) / 밥 + 국 + 반찬 / 밥 + 반찬 2 |

- 한 끼 기준(하루의 1/3): 열량 = 성별 하루 열량(남 2,500 / 여 2,000 / 미선택 2,200kcal)의 80~120%, 나트륨 ≤ 767mg(하루 2,300mg), 단백질 ≥ 15g, 당류 ≤ 25g(정보 있을 때)
  - 저나트륨: 나트륨 ≤ 600mg / 저칼로리: 열량 60~90% / 고단백: 단백질 ≥ 25g / 저당: 당류 ≤ 15g / 저포화지방: 포화지방 ≤ 5g / 고식이섬유: 식이섬유 ≥ 8g
- 제약(반드시 지킴): 제외 식품(이름 낱말, 프로필 또는 화면 입력), 한 끼로 볼 열량(목표 범위의 0.75~1.25배), 나트륨 안전 상한(목표의 1.5배)
- **적합도 점수** (기획서 6-4) = Σ 가중치 × 이탈량 ÷ 기준값 (주목표 3, 나머지 1; 상한은 넘친 양, 하한은 모자란 양, 범위는 벗어난 양). 목표: 열량 범위·나트륨 상한·단백질 하한·당류 상한(정보 있을 때)·탄수화물 범위(개인 목표에 있을 때). 모두 지킨 조합끼리는 주목표 방향으로 정렬, 동점은 품목 id 순(결정론적)
- **결과 상태** (6-5): 목표 충족 / 일부 미달(가장 가까운 조합) / 조합 없음(추천하지 않음) / 정보 부족(주목표 영양소가 없는 품목)
- **추천 이유**: 목표마다 계산값을 넣은 문장 (예: "나트륨 520 mg — 한 끼 기준 600 mg 이하 (87%)", "단백질 12 g — 하한 15 g보다 3 g 부족")
- 같은 주식은 한 번만
- 속도: 편의점은 약 37만 조합을 평가하므로 순위는 점수만으로 정하고, 화면에 보일 6개에만 추천 이유 문장을 만든다 (약 4.6초 → 0.3초, 결과는 같음)
- 회원은 "내 식사로 저장" → 마이페이지 "저장한 식사 조합"(`saved_meals`). 저장 시점의 품목·영양값을 남겨 후보를 다시 적재해도 유지, 같은 조합은 하나만
- 밥은 쌀밥 1공기 210g(식약처 1회 제공량)
- 데이터 정리:
  - 주식은 열량 200kcal·나트륨 100mg 이상만(밥·잡곡밥만인 상품 제외), 밀키트·분말 제외, 음료는 액체·250kcal 이하
  - 레시피 1인분 정보는 원본 오류가 있어 탄단지 환산 열량과 35% 넘게 어긋나거나, 나트륨 20mg 미만이거나, 계산 엔진 값과 4배 넘게 다르면 제외
- 한계: 가공식품 파일은 포털 다운로드 상한(5만 행)으로 일부만 들어 있고, 실제 편의점 판매 여부는 데이터에 없다

## 개인 레시피 (회원)

마이페이지 → "새 레시피 등록"(`/myrecipes/new`). 재료·조리 순서를 한 줄에 하나씩 적는다.

- **재료 분석해 보기**: 저장 전에 재료별 중량(g)·연결 식품·계산 안 되는 재료를 미리 본다
- 저장하면 공공 레시피와 같은 규칙(파서 → 환산표·확인된 개당 중량 → 식품 매칭)으로 분석해 `recipes`(owner_id) / `recipe_ingredients` / `recipe_steps`에 넣는다
  → 상세·영양 계산·감량/대체·맞춤 레시피 저장·CSV를 그대로 쓴다
- **본인만** 볼 수 있다: 다른 회원·비회원은 상세·조절·CSV·API 모두 404, 레시피 검색·음식 종류 목록에서도 빠진다
- 수정·삭제는 주인만. `load-recipes`는 공공 레시피만 바꾸고, 개인 레시피는 최신 매칭 규칙으로 다시 분석한다
- 웹 분석은 `data/mapping/unit-conversions.csv`(match 단계 결과)와 수동 매핑 CSV를 읽는다 (`IngredientAnalyzer`)

## 영양 퀴즈 게임 (브라우저에서 실행되는 별도 프로그램)

`/game` (메뉴 **영양 퀴즈**). 편의점·외식·직접 조리 메뉴 두 가지 중 고른 영양소가 **더 많은 쪽 / 더 적은 쪽**을 맞힌다. 값은 식사 조합 후보(`meal_items`)의 1회 제공량 공공 데이터다.

| 구분 | 내용 |
| --- | --- |
| 실행 위치 | 브라우저 (`static/js/nutrition-game.js`). 서버는 문제 재료만 준다: `GET /api/game/foods?nutrient=SODIUM` (무작위 300개, 영어 화면은 번역이 있는 이름만) |
| 영양소 | 나트륨·당류·열량·포화지방·식이섬유·단백질 |
| 난이도 | 쉬움(2배 이상 차이, 12초) · 보통(1.35~2배, 10초) · 어려움(1.35배 미만, 8초). 두 값의 비율로 문제를 고른다 |
| 규칙 | 15문제, 목숨 3개, 시간 초과는 오답. 점수 = (100 + 남은 초 × 10) × 콤보 배율(연속 정답마다 +0.1, 최대 2배) × 난이도 배율 |
| 결과 | 1일 기준치(식약처 영양성분 기준치) 대비 % 막대, 최고 기록(영양소×난이도별. 로그인 회원은 `game_records` 테이블에 본인 기록만 저장, `/api/game/records`(GET·POST), 서버가 나올 수 없는 점수는 거부. 비회원은 브라우저 `localStorage`. 랭킹 없음), 틀린 문제 복습, 해당 목표의 식사 조합 추천으로 이동 |
| 조작 | 마우스·터치, 키보드 `1`/`←`, `2`/`→`, `Enter` |
| 대기 화면 | 검진 파일을 읽는 두 경우 모두 같은 대기 화면(`health/wait.html`)에 게임을 넣었다: **PDF 수치 읽기**(`/mypage/health/extract`)와 **사진 AI 판독**(`/mypage/health/ai/wait`). 게임 아래에 읽기 경과 시간이 보이고, 끝나면 "수치 읽기가 끝났습니다 / 판독이 끝났습니다"와 **게임 끝내고 결과 보기** 버튼이 나온다(누르면 점수를 기록하고 결과 화면으로). **자동으로 넘어가지 않고 항상 버튼을 눌러야** 결과로 간다(이미 읽은 파일도 같음, 게임을 안 했으면 버튼 이름은 "결과 보기") |

게임 규칙 시험(브라우저 없이): `node src/test/js/nutrition-game.test.js`

## 웹 공통: 예외 처리·로그 (수업 11·12장)

- **예외**: 없는 레시피는 `RecipeNotFoundException`(`@ResponseStatus(404)`) → `RecipeController`의 `@ExceptionHandler`가 `error/recipe.html`(요청 번호·주소 표시). 본인 것이 아닌 파일·검진 결과는 `ResourceNotFoundException`(404). 그 밖의 예외는 `exception/CommonException`(`@ControllerAdvice`) → `error/common.html`, 내부 메시지는 로그에만
- **로그**: Log4j2(`resources/logging/log4j2.xml`, 기본 로그백 제외). `interceptor/MonitoringInterceptor`가 모든 요청의 URL·시작/종료 시각·소요 시간을 콘솔과 `logs/monitor.log`(하루 단위, 30일 보관)에 남긴다. 비밀번호·검진 수치 등 요청 본문은 기록하지 않는다

## 파일 업로드·다운로드

| 기능 | 주소 | 접근 |
| --- | --- | --- |
| 레시피 CSV 다운로드 | `GET /recipes/{id}/download` | 누구나 |
| 맞춤 레시피 CSV 다운로드 (감량·대체 적용, 전후 비교 포함) | `GET /recipes/{id}/download?goal=..&option=..` | 누구나 |
| 레시피 즐겨찾기 켜기·끄기 (상세 화면 이름 옆 ☆/★) | `POST /recipes/{id}/favorite` | 회원 (공공 레시피·본인 개인 레시피) |
| 즐겨찾기 빼기 (마이페이지 목록) | `DELETE /mypage/favorites/{id}` (폼은 `_method=delete`) | 본인만 |
| 즐겨찾기 REST API (JSON) | `GET /api/favorites`, `PUT /api/favorites/{recipeId}`, `DELETE /api/favorites/{recipeId}` | 회원 (CSRF 헤더 필요) |
| 건강검진 PDF·사진 업로드 (JPG·PNG·WEBP) | `POST /mypage/checkups` | 회원 |
| 검진표 사진 AI 판독 (동의 체크 필수) | `POST /mypage/health/ai` | 본인 파일만 |
| 내 검진 파일 다운로드·삭제 | `GET /mypage/checkups/{id}/file`, `POST /mypage/checkups/{id}/delete` | 본인만 (다른 회원 파일은 404) |

- 업로드 검증: 확장자(`.pdf`·`.jpg`·`.png`·`.webp`) + 파일 내용의 서명(PDF `%PDF-`, JPEG `FFD8FF` 등)이 맞아야 하고 10MB 이하
- 저장: 공개 폴더 밖 `uploads/`(환경변수 `UPLOAD_DIR`로 변경)에 임의 이름(UUID)으로 저장, 원래 이름은 DB에만 보관. 파일 내용은 `HEALTH_DATA_KEY`로 AES-256-GCM 암호화해 저장하고(저장 이름을 AAD로 묶음), 내려받기·수치 추출 때만 메모리에서 복호화한다. 암호화 기능 전에 올린 평문 파일도 그대로 읽는다
- CSV는 UTF-8(BOM)이라 엑셀에서 한글이 깨지지 않는다

## 건강검진 수치 추출과 영양 목표 추천

마이페이지에서 올린 검진 PDF의 **"수치 추출"** → (대기 화면: 영양 퀴즈 게임 + 읽기 진행) → 추출값 확인·수정 → 저장 → 항목별 판정과 추천 목표. PDF 없이 직접 입력도 가능.

- 추출 (`checkup/CheckupExtractor`): PDFBox로 글자를 읽고, 항목 동의어(`TG`·`중성지방`·`트리글리세라이드` 등)를 찾아 **이름 바로 뒤의 첫 숫자**를 결과값으로 쓴다(같은 줄의 참고치는 쓰지 않음). 혈압은 `138/88`, 검진일도 읽는다. 사람 수치로 불가능한 값은 버린다. AI 사용 안 함
- 항목 이름 뒤에 값이 없고 줄이 끝나면 다음 줄(최대 3줄)에서 값을 찾는다: 표 위 워터마크 글자나 셀 줄바꿈으로 값이 다음 줄로 밀린 결과표 대응. 숫자 없는 짧은 조각은 건너뛰고, 다른 항목 이름이나 설명 문장이 나오면 멈춘다
- PDF 수치 읽기는 **백그라운드 작업**: `/mypage/health/extract`가 읽기를 시작하고 대기 화면이 2초마다 `/mypage/health/extract/status`를 묻는다. 기다리는 동안 [영양 퀴즈 게임](#영양-퀴즈-게임-브라우저에서-실행되는-별도-프로그램)을 할 수 있고, 다 읽으면 게임 아래에 알림과 "게임 끝내고 결과 보기" 버튼. 읽은 결과는 확인 폼이 다시 읽지 않도록 30분간 메모리에만 둔다
- 파일 올리기·저장 중에는 로딩창을 띄운다 (`static/js/loading.js`, `data-loading`)
- 글자가 없는 PDF(스캔본)와 사진은 아래 AI 판독 또는 직접 입력
- 저장: 사용자가 확인한 값만 저장, 값의 출처(PDF 추출 / AI 판독 / 추출 후 수정 / 직접 입력)를 함께 기록
- 검사 항목 14개: 혈압(수축기·이완기), 공복혈당, 당화혈색소, 콜레스테롤(총·HDL·LDL), 중성지방, 체질량지수, 허리둘레, AST·ALT, 크레아티닌, eGFR
- **사진·스캔 PDF AI 판독** (`checkup/GeminiCheckupVision`): 결과표 사진(JPG·PNG·WEBP) 또는 글자 없는 PDF는 회원이 안내를 읽고 동의 체크 후 "AI로 수치 읽기"를 누를 때만 Gemini로 보낸다
  - 보내는 것: 그 파일 한 장(회원 정보는 붙이지 않음). 사진에 이름 등이 보이면 그대로 전송되므로 수치 부분만 잘라 올리도록 안내, 무료 등급은 입력이 Google 서비스 개선에 쓰일 수 있음을 안내
  - 본인 결과값만 읽고 참고치·추측 금지를 지시, 받은 값은 항목별 가능 범위·혈압 쌍 규칙으로 다시 거름. 요청·응답 내용과 수치는 로그에 남기지 않음
  - 결과는 후보일 뿐: 폼에 "AI 판독" 표시, 회원이 원본과 비교해 확인한 값만 저장(출처 `AI_EXTRACTED`/`USER_EDITED`). 키가 없으면 직접 입력 안내
  - 글자가 있는 PDF는 기존 규칙 추출만 쓰고 AI로 보내지 않는다
  - 판독은 **백그라운드 작업**: 동의 후 대기 화면(`/mypage/health/ai/wait`, PDF와 같은 화면·같은 게임)이 2초마다 상태를 묻고, 끝나면 알림과 결과 버튼(항상 버튼을 눌러야 확인 폼으로). 화면을 닫아도 계속되며 최대 5분
  - 큰 사진은 긴 변 1600px JPEG로 줄여 보내고, 생각 단계를 낮춰(`thinkingLevel: low`) 응답을 줄인다. 같은 회원은 한 번에 하나, 성공한 결과는 30분간 메모리에 두어 다시 눌러도 재전송하지 않음
  - 실패 안내: 분당 한도(429, 알려 준 시간만큼 기다려 재시도), 혼잡(503), 시간 초과, 키 오류
- **암호화**: 검진 수치와 올린 검진 파일(PDF·사진)은 AES-256-GCM으로 암호화해 저장. 키는 환경변수 `HEALTH_DATA_KEY`(32바이트 Base64). `application.properties`의 기본 키는 로컬 개발용
- 판정·추천: `src/main/resources/checkup-rules.csv` (보건복지부 고시 「건강검진 실시기준」 별표 4 기본, 당화혈색소는 대한당뇨병학회, 체질량지수·허리둘레 단계는 대한비만학회 기준, **원문 대조 후 사용**). 질환 의심 범위(HDL 40 미만 포함)면 의료기관 상담 안내를 먼저, 신장 수치 이상이면 단백질 증가 추천 안 함, 저체중(BMI 18.5 미만)은 판정만 하고 열량을 줄이는 목표는 만들지 않음. 추천 목표는 `/recipes?goal=...`로 레시피 화면까지 이어진다
- 단독 실행 추출기 (웹과 별도 프로그램):

```bash
./gradlew extractCheckup --args="검진결과.pdf"
```

## 코드 연결 구조

GitHub에서 아래 도식이 그림으로 보인다(Mermaid).

### 1. 전체 그림

데이터를 만드는 쪽(`importData`, 웹과 별도 실행)과 쓰는 쪽(웹 앱)이 **DB를 사이에 두고** 나뉜다.
영양 계산·판정·조합 같은 핵심 계산은 DB와 무관한 순수 Java 모듈이라 양쪽에서 같이 쓴다.
영양 퀴즈 게임은 브라우저에서 실행되고, 서버는 문제 재료(JSON)만 준다.

```mermaid
flowchart LR
    subgraph EXT["외부 데이터"]
        API1["식품안전나라<br/>레시피 API"]
        API2["공공데이터포털<br/>식품성분 API"]
        CSV1["표준데이터 CSV<br/>수산물·음식·가공식품"]
        GEM["Gemini API<br/>무료 등급"]
    end

    subgraph PIPE["데이터 구성 프로그램 (pipeline, importData)"]
        COL["collect"]
        MAT["stats · match<br/>파싱·식품 연결·단위 환산"]
        REV["ai-review<br/>AI 교차검토"]
        TR["ai-translate<br/>영어 이름·조리 순서 번역"]
        LOAD["load-foods · load-recipes<br/>load-meals (batchUpdate)"]
    end

    subgraph FILES["저장소 안의 파일 (data/)"]
        RAW["raw/ 원본"]
        MAP["mapping/ 연결·환산·대체 규칙<br/>(사람·AI 확인 O/AI/X)<br/>translations-en.csv"]
        PARSED["parsed/ 가공 결과"]
    end

    DB[("MySQL<br/>19개 테이블")]

    subgraph WEB["웹 앱 (Spring Boot + Thymeleaf)"]
        CTRL["controller"]
        SVC["service"]
        I18N["i18n Translator<br/>영어 화면"]
    end

    subgraph CORE["순수 계산 모듈 (DB 무관)"]
        NUT["nutrition<br/>영양 계산·역할 판단"]
        CHK["checkup<br/>검진 추출·판정"]
        GOAL["goal<br/>개인 목표 규칙"]
        PLAN["MealPlanner<br/>식사 조합"]
    end

    BROWSER(["브라우저<br/>nutrition-game.js<br/>favorite.js"])

    API1 & API2 --> COL --> RAW
    CSV1 --> RAW
    RAW --> MAT --> MAP & PARSED
    MAP --> REV --> MAP
    REV -.공개 데이터만.-> GEM
    TR -.공개 데이터만.-> GEM
    TR --> MAP
    RAW & MAP & PARSED --> LOAD --> DB
    BROWSER --> CTRL --> SVC --> DB
    SVC --> CORE
    CTRL --> I18N
    MAP -.번역 파일.-> I18N
    LOAD --> NUT
    SVC -.검진표 사진 · 회원 동의 시.-> GEM
```

### 2. 데이터 파이프라인 (`./gradlew importData --args="단계"`)

앞 단계(collect·stats·match)는 DB 없이 파일만 만들고, 마지막 `load-*` 단계만 웹 서버 없이 스프링을 띄워(`WebApplicationType.NONE`) DB에 넣는다.

| 단계 | 입력 | 출력 | 키·네트워크 |
| --- | --- | --- | --- |
| `collect` | 공공 API | `data/raw/cookrcp01`, `data/raw/food-*` | API 키 필요 |
| `stats` · `match` | 원본 레시피 재료 문장, 식품 목록 | `data/mapping/*.csv`, `data/parsed/*.csv`, 리포트 | 없음 |
| `ai-review` | 확인 대기 제안 (식품 연결·대체 규칙·개당 중량) | `data/mapping/*.csv`의 `confirmed`=AI, `data/review/` | Gemini 키 |
| `ai-translate` | 레시피·재료·식사 후보·식품 이름, 조리 순서·저염 팁 (공개 데이터) | `data/mapping/translations-en.csv` (영어 화면용) | Gemini 키 (무료 하루 한도로 나눠 실행) |
| `load-foods` | `data/raw/food-*` | `foods`, `nutrition_definitions`, `food_nutrients`, `data_versions` | 없음 |
| `load-recipes` | 원본 + `data/mapping` | `recipes`, `recipe_ingredients`, `recipe_steps`, `substitute_pool`, `ingredient_analysis` | 없음 |
| `load-meals` | `data/raw/meals`, 레시피, `data/parsed` | `meal_items` | 없음 |

```mermaid
flowchart TB
    R1["레시피 원본<br/>재료 문장 '간장 2큰술(30g)'"] --> P["IngredientParser<br/>이름·양·단위 (정규식)"]
    P --> M["FoodMatcher<br/>식품 코드 + 등급<br/>EXACT / MANUAL_CONFIRMED / SIMILAR"]
    P --> U["UnitConversions<br/>큰술·개 → g<br/>(원문 병기의 중앙값)"]
    HUMAN["사람 확인 CSV<br/>ingredient-mappings-manual<br/>unit-conversions-manual"] --> M & U
    M --> RS["IngredientResolver<br/>재료 한 줄 = 식품 + g"]
    U --> RS
    FL["FoodLoader"] -->|"5,000행씩 batchUpdate"| FN[("foods · food_nutrients")]
    RS --> RL["RecipeLoader<br/>공공 레시피만 지우고 다시"]
    RL --> RI[("recipes · recipe_steps<br/>recipe_ingredients")]
    RL --> IA["IngredientAnalysisWriter<br/>조리·영양 역할 2축"]
    IA --> IAT[("ingredient_analysis")]
    POOL["mapping/substitute-pool.csv<br/>(X 보류는 제외)"] --> RL --> SP[("substitute_pool")]
    ML["MealItemLoader<br/>1회 제공량 기준"] --> MI[("meal_items")]
    FN -.식품 id.-> RL
    RI -.레시피 1인분.-> ML
```

적재 순서는 `load-foods → load-recipes → load-meals` (뒤 단계가 앞 단계 결과를 참조한다).

### 3. 웹 앱 계층 (컨트롤러 → 서비스 → 계산)

```mermaid
flowchart LR
    subgraph C["controller"]
        HOME["HomeController"]
        RC["RecipeController<br/>RecipeApiController"]
        FAC["FavoriteApiController<br/>(REST)"]
        MRC["MyRecipeController"]
        MC["MealController"]
        MPC["MyPageController"]
        HC["HealthController"]
        GC["GoalController"]
        MBC["MemberController"]
        GAC["GameController"]
    end

    subgraph S["service"]
        RS["RecipeService<br/>RecipeNutritionService"]
        SS["SubstitutionService<br/>감량·대체"]
        EX["RecipeExportService<br/>SavedRecipeService"]
        FS["FavoriteService"]
        MRS["MyRecipeService"]
        MPS["MealPlanService<br/>SavedMealService"]
        CFS["CheckupFileService"]
        HCS["HealthCheckupService<br/>(백그라운드 작업)"]
        PGS["PersonalGoalService"]
        MS["MemberService"]
        GS["GameService"]
    end

    subgraph M["순수 계산 · 외부"]
        NE["NutritionEngine"]
        IRC["IngredientRoleClassifier<br/>IngredientAnalysis"]
        MP["MealPlanner"]
        CE["CheckupExtractor (PDFBox)<br/>CheckupRules"]
        GR["GoalRules"]
        GV["GeminiCheckupVision"]
        IA2["pipeline<br/>IngredientAnalyzer"]
    end

    RC --> RS & SS & EX & FS
    FAC --> FS
    MRC --> MRS
    MC --> MPS
    MPC --> CFS & FS & MPS & EX
    HC --> HCS & PGS
    GC --> PGS
    MBC --> MS
    GAC --> GS

    RS --> NE
    SS --> RS
    SS --> NE & IRC
    EX --> SS
    MRS -->|재료 분석| IA2
    MPS --> MP
    MPS --> PGS
    PGS --> GR
    PGS --> HCS
    HCS --> CE & GV
    HCS --> CFS
```

| 기능 | 화면 → 서비스 | 쓰는 테이블 |
| --- | --- | --- |
| 레시피 검색·상세·영양 | `RecipeController` → `RecipeService` → `NutritionEngine` | `recipes`, `recipe_ingredients`, `foods`, `food_nutrients` |
| 감량·대체·전후 비교 | `RecipeController` → `SubstitutionService` | 위 + `substitute_pool`, `recipe_steps`, `ingredient_analysis` |
| 맞춤 레시피 저장·CSV | `RecipeController` → `SavedRecipeService`·`RecipeExportService` | `user_substitutions` |
| 레시피 즐겨찾기 | `RecipeController`·`FavoriteApiController`(REST) → `FavoriteService` (레시피 번호로 저장) | `recipe_favorites` |
| 개인 레시피 | `MyRecipeController` → `MyRecipeService` → `IngredientAnalyzer` | `recipes`(owner_id), `recipe_ingredients`, `ingredient_analysis` |
| 식사 조합 | `MealController` → `MealPlanService` → `MealPlanner` | `meal_items`, `saved_meals` |
| 검진 업로드 | `MyPageController` → `CheckupFileService` (파일 서명 검사, `uploads/`에 UUID 이름) | `checkup_files` |
| 검진 읽기·판정·저장 | `HealthController` → `HealthCheckupService` (PDF 읽기·AI 판독은 백그라운드) | `health_checkups`, `checkup_values`(암호화) |
| 개인 목표 | `GoalController` → `PersonalGoalService` → `GoalRules` | `member_profiles`, `nutrition_goal_items` |
| 영양 퀴즈 | `GameController` → `GameService` (문제 재료 JSON) + 브라우저 `nutrition-game.js` | `meal_items` (읽기만) |
| 회원 | `MemberController` → `MemberService` | `users` |

### 4. 요청 하나가 지나가는 길

```mermaid
flowchart LR
    REQ(["요청"]) --> SEC["SecurityConfig<br/>로그인 · CSRF"]
    SEC --> INT["인터셉터<br/>MonitoringInterceptor(로그)<br/>LocaleChangeInterceptor(lang)"]
    INT --> BIND["@InitBinder · @Valid<br/>바인딩 · 검증"]
    BIND --> CT["Controller<br/>Principal로 본인 확인"]
    CT --> SV["Service<br/>@Transactional"]
    SV --> DBX[("MySQL<br/>JPA · JdbcTemplate")]
    CT --> OUT["화면(Thymeleaf) / JSON / redirect"]
    CT -.예외.-> EH["@ExceptionHandler<br/>@ControllerAdvice CommonException"]
```

### 5. 핵심 흐름: 검진 → 목표 → 추천

검진 결과 하나가 목표를 만들고, 그 목표가 레시피 조절과 식사 조합의 기본값이 된다.
PDF 읽기와 사진 AI 판독은 모두 백그라운드 작업이고, 기다리는 동안 대기 화면에서 영양 퀴즈를 할 수 있다.

```mermaid
sequenceDiagram
    actor U as 회원
    participant P as MyPageController
    participant H as HealthController
    participant HS as HealthCheckupService
    participant AI as GeminiCheckupVision
    participant G as PersonalGoalService
    participant M as MealController·RecipeController

    U->>P: 검진 PDF 또는 사진 올리기 (파일 서명 검사)
    alt 글자 있는 PDF
        U->>H: 수치 추출 (GET /extract)
        H->>HS: startExtract (백그라운드, PDFBox + 규칙)
    else 사진·스캔 PDF (동의 시)
        U->>H: AI로 읽기 (POST /ai, 동의 체크)
        H->>HS: startAiRead (백그라운드)
        HS->>AI: 결과표 이미지 한 장
        AI-->>HS: 수치 후보 (범위 검사)
    end
    H-->>U: 대기 화면 (위: 영양 퀴즈 / 아래: 경과 시간)
    loop 2초마다
        U->>H: 상태 확인 (/status, JSON)
    end
    H-->>U: 끝남 알림 + "게임 끝내고 결과 보기" 버튼
    U->>H: 버튼 → 수치 확인 폼 (후보일 뿐)
    U->>H: 확인·수정 후 저장
    H->>HS: 암호화 저장 (@Transactional) + CheckupRules 판정
    H->>G: regenerate()
    G->>G: GoalRules (판정 + 프로필 → 하루 목표)
    Note over G: 혈압→저나트륨, 비만→저칼로리,<br/>혈당→저당, 콜레스테롤→저포화지방,<br/>보조: 식이섬유·단백질
    U->>M: 레시피 조절 / 식사 조합
    M->>G: 주목표·하루 기준 (÷3 = 한 끼)
    M-->>U: 감량·대체 후보 / 조합 추천 (이유·상태 표시)
```

### 패키지

| 패키지 | 역할 |
| --- | --- |
| `controller` | MVC 컨트롤러, REST 컨트롤러(`RecipeApiController`, `FavoriteApiController`), 공통 모델 속성 |
| `service` | 비즈니스 로직 (DB 조회·저장, 계산 모듈 호출) |
| `nutrition` | 영양 계산 엔진, 재료 역할 판단 (DB 무관 순수 계산) |
| `goal` | 개인 영양 목표 규칙: 에너지필요추정량, 검진 판정 → 목표 (DB 무관) |
| `checkup` | 검진 PDF 수치 추출·판정 규칙, Gemini 사진 판독 |
| `validator` | 사용자 정의 유효성 검사 (`@UniqueUsername`, `PasswordConfirmValidator`) |
| `interceptor` | 요청 URL·소요 시간 로그 (`MonitoringInterceptor`, Log4j2 → `logs/monitor.log`) |
| `exception` | `@ResponseStatus` 예외, 전역 예외 처리(`CommonException`) |
| `game` | 영양 퀴즈 게임 화면과 문제 재료 API (게임 진행은 `static/js/nutrition-game.js`) |
| `i18n` | 영어 화면용 번역 (`Translator`: 서버 문장 틀·데이터 이름) |
| `pipeline` | 데이터 구성 프로그램 (`importData`), 재료 파싱·매칭·적재 |
| `repository` | Spring Data JPA |
| `domain` | 엔티티, 목표 프리셋(`NutritionGoal`) |
| `dto` | 폼 객체와 검증 |
| `config` | 보안, 검진 수치 암호화, 다국어(`MessageConfig`), 유효성 메시지(`ValidationConfig`), 인터셉터 등록(`LoggingConfig`) |

파일 하나하나의 설명(메인 112 · 테스트 29 · 리소스 37): [docs/code-files.md](docs/code-files.md)

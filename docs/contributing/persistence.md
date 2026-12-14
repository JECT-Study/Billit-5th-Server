# 영속성 가이드

## 기술과 책임

DB는 PostgreSQL, 영속성 기술은 Spring Data JPA를 사용하며, 동적 JPQL 조회는 Kotlin JDSL로 작성합니다. DB 접근과 매핑은 해당 업무의 Repository Adapter와 영속성 코드가 담당합니다. 여러 Repository 호출의 실행 순서와 트랜잭션 경계는 유스케이스가 소유합니다.

JPA의 변경 감지와 지연 로딩을 트랜잭션 경계 안에서 다룹니다. HTTP DTO에 Entity를 직접 노출하거나 응답 직렬화 과정에서 지연 로딩에 의존하지 않습니다. 조회 결과는 API 계약에 필요한 값으로 변환합니다.

## 스키마와 Entity 매핑

테이블, 컬럼, enum, 제약과 인덱스 이름은 [DB 네이밍 가이드](database-naming.md)를 따릅니다.

JPA의 자동 스키마 생성과 변경은 사용하지 않습니다. 모든 프로필과 DB 통합 테스트에서 `spring.jpa.hibernate.ddl-auto: validate`를 유지합니다. 스키마 정의의 기준은 `src/main/resources/db/migration`의 Flyway SQL입니다. Entity 매핑은 해당 스키마와 일치시킵니다.

Entity annotation은 ORM 매핑과 실행에 필요한 설정을 표현합니다. DDL 생성만을 위한 속성으로 DB 스키마를 중복 정의하지 않습니다.

| 구분 | 기준 |
| --- | --- |
| 매핑과 실행에 필요한 설정 | 테이블과 컬럼 이름, 식별자 생성 전략, 관계 매핑, 값 변환, `@Version`, `insertable`, `updatable` 등을 선언합니다. |
| DDL 생성 전용 설정 | 유니크 제약, 인덱스, DDL용 FK 이름과 `columnDefinition`은 스키마 정의에서 관리합니다. |
| 매핑과 실행에도 영향을 주는 설정 | nullability, 관계의 `optional`, JDBC 타입은 실행에 필요한 이유를 확인하고 DB 정의와 일치시킵니다. |

유니크 제약은 DB에 정의하고, Entity에는 매핑에 필요한 속성만 선언합니다.

컬럼 매핑 예시입니다.

```kotlin
@Column(name = "email")
val email: String
```

`@JoinColumn(name = "account_id")`처럼 관계 매핑에 필요한 설정은 유지합니다. 식별자 생성 전략처럼 DB 정의와 ORM 실행 양쪽에 필요한 설정은 중복 금지 대상이 아닙니다.

`validate`가 모든 제약과 인덱스를 검증한다고 가정하지 않습니다. 실제 PostgreSQL에서 제약 위반과 업무 오류 변환을 검증합니다. 시각 타입과 저장 형식은 [시간 처리](../operations/time.md)를 따릅니다.

## Flyway migration

### 파일과 버전

SQL은 `src/main/resources/db/migration`에서 관리합니다. 파일명은 UTC 기준 `VyyyyMMddHHmmss__설명.sql`을 사용하며 설명은 영문 snake_case로 작성합니다.

```text
V20261015060000__create_trip.sql
V20261015060100__add_trip_status.sql
```

같은 버전을 중복 사용하지 않습니다. 이미 병합한 migration은 수정, 삭제하거나 이름을 바꾸지 않습니다. 변경은 새 migration으로 추가합니다. 최초 prod 배포 시에도 개발 중 쌓인 이력을 유지하고 하나의 초기 파일로 통합하지 않습니다. 서비스 릴리스 버전과 migration 버전은 별도로 관리합니다.

아직 병합하지 않았고 공유 환경에도 적용하지 않은 파일이 최신 migration보다 낮은 버전이면 최신 버전 뒤로 조정합니다. 이미 공유 환경에 적용했다면 파일명을 바꾸거나 이력을 강제로 수정하지 말고 적용 이력을 확인해 전환 방식을 합의합니다.

### 실행

`local`, `test`, `dev`, `prod` 모두 애플리케이션 기동 시 Flyway를 실행하고, Hibernate는 migration 적용 후 스키마를 검증합니다. Testcontainers도 운영과 같은 migration을 사용하며 테스트용 자동 DDL로 대체하지 않습니다.

- `validate-on-migrate: true`로 적용 이력과 체크섬을 검증합니다.
- `validate-migration-naming: true`로 잘못된 파일명을 거절합니다.
- `out-of-order: false`로 적용된 최신 버전보다 낮은 migration의 뒤늦은 실행을 허용하지 않습니다.
- `baseline-on-migrate: false`를 유지합니다. 기존 테이블이 있는 DB에 자동으로 기준 이력을 만들지 않습니다.
- `clean-disabled: true`를 유지합니다. 오류 해결을 위해 공유 DB를 초기화하거나 `repair`로 불일치를 무조건 덮지 않습니다.

Flyway 이력이 없는 기존 DB에 적용할 때는 스키마, 보존 데이터와 기준 버전을 확인하고 별도 전환 절차를 합의합니다.

### 병렬 작업

타임스탬프는 버전 중복을 줄이는 수단이며 병합 순서와 SQL 충돌을 보장하지 않습니다. PR은 최신 대상 브랜치를 합친 결과로 검증하고, 대상 브랜치가 바뀌면 다시 검증합니다.

## 스키마 문서

[스키마 문서](../schema/README.md)는 migration을 적용한 DB에서 [tbls](https://github.com/k1LoW/tbls)로 생성한 테이블 정의와 ERD입니다. 직접 수정하지 않습니다. 생성 설정은 [`tbls.yml`](../../tbls.yml)에서 관리합니다.

migration이나 `tbls.yml`을 변경하면 Docker를 실행한 상태로 저장소 루트에서 문서를 다시 생성하고 같은 PR에 포함합니다.

```bash
scripts/schema-docs.sh
```

- 테이블을 추가하면 `tbls.yml`의 `viewpoints`에서 소유 업무의 `tables`와 소유 그룹에 넣습니다. 다른 업무의 테이블을 외래 키로 참조하면 그 테이블을 `tables`와 `다른 업무` 그룹에 넣습니다.
- PR의 `Schema Docs` 워크플로가 `scripts/schema-docs.sh check`로 문서가 migration 결과와 일치하는지 검사합니다.

## Base Entity

생성과 수정 시각을 공통으로 관리하는 Entity는 `@MappedSuperclass`로 선언한 추상 `BaseEntity`를 상속합니다. BaseEntity는 생성과 수정 시각의 자동 기록을 담당합니다. 삭제 시각과 삭제 여부 확인, 삭제의 업무 규칙과 상태 변경은 해당 업무의 Entity와 유스케이스에서 관리합니다. 공통 필드 전체가 필요하지 않은 Entity에 상속을 강제하지 않습니다.

| 프로퍼티 | 컬럼 | 기준 |
| --- | --- | --- |
| `createdAt` | `created_at` | 최초 저장 시 기록하고 이후 변경하지 않습니다. |
| `updatedAt` | `updated_at` | 최초 저장 시 생성 시각과 같은 값으로 기록하고 Entity 수정 시 갱신합니다. |

두 시각은 `Instant`로 선언합니다. 타입과 DB 저장 형식은 [시간 처리](../operations/time.md)를 따릅니다. 외부 코드가 시각을 임의로 변경하지 못하도록 setter를 제한합니다. 저장 전 미설정 상태를 표현하려면 nullable 타입을 사용하고 임의의 과거 시각을 기본값으로 넣지 않습니다. 상속 Entity의 테이블에는 Flyway migration으로 생성과 수정 시각 컬럼을 정의합니다. 논리 삭제를 사용하는 업무의 Entity에만 `deletedAt`을 선언하고, 해당 테이블의 `deleted_at`은 nullable `TIMESTAMPTZ`로 정의합니다.

식별자와 생성 전략은 개별 Entity에서 정의합니다. 별도의 삭제 여부 플래그, 업무 상태와 `@Version`은 해당 업무의 요구사항에 따라 선언하고 Base Entity에 일괄 추가하지 않습니다. `equals`, `hashCode`와 `toString`도 공통 필드만으로 일괄 구현하지 않습니다.

### 삭제와 조회

논리 삭제를 사용하는 Entity는 `isDeleted()`로 삭제 여부를 확인합니다. 해당 Entity의 `deletedAt`이 `null`이 아니면 `true`를 반환합니다.

논리 삭제는 개별 Entity의 `delete(deletedAt: Instant)`처럼 의도를 드러내는 업무 메서드에서 `deletedAt`을 설정합니다. 수정 잠금이나 정산 점유처럼 다른 요청과 경합하는 조건을 지켜야 하는 논리 삭제는 [ExpenseRepository](../../src/main/kotlin/com/ject/module/expense/domain/ExpenseRepository.kt)의 `deleteExpenseIfUnlocked`처럼 조건부 UPDATE 한 번으로 `deleted_at`과 `updated_at`을 함께 기록하고, 변경된 행 수로 실패를 판별합니다. 유스케이스는 주입받은 `Clock`에서 시각을 구해 전달합니다. 삭제 가능 조건, 중복 삭제와 복구 정책은 해당 업무에서 정의하며 BaseEntity에 공통 삭제 동작을 넣지 않습니다.

`@SQLDelete`, `@SQLRestriction`, `@Where`, `@SoftDelete`나 전역 필터로 삭제 동작과 조회 조건을 암묵적으로 적용하지 않습니다. 논리 삭제를 `Repository.delete()`나 `deleteById()`로 표현하지 않습니다. 물리 삭제는 해당 업무에서 명시적으로 허용한 경우에만 실행합니다.

삭제되지 않은 데이터의 조회는 `findByIdAndDeletedAtIsNull(id)`, 존재 확인은 `existsByIdAndDeletedAtIsNull(id)`처럼 Spring Data JPA 메서드 이름에 조건을 드러냅니다. 삭제된 데이터는 `DeletedAtIsNotNull`로 표현합니다. 직접 작성한 JPQL과 SQL에도 같은 조건을 명시합니다. 삭제 여부를 제한하지 않는 `findById()` 등의 조회는 삭제된 데이터를 포함하는 업무에서만 사용합니다.

### 시각 기록

시각은 Spring Data JPA Auditing의 `@CreatedDate`, `@LastModifiedDate`와 `AuditingEntityListener`로 기록합니다. `DateTimeProvider`는 주입받은 `Clock`에서 시각을 구합니다. Auditing 활성화와 provider Bean은 설정 클래스에 두며 메인 클래스에 추가하지 않습니다. API와 설정 방식은 [Spring Data JPA Auditing](https://docs.spring.io/spring-data/jpa/reference/auditing.html)을 따릅니다.

같은 필드에 Auditing, Hibernate 시각 생성 annotation과 DB 자동 갱신을 중복 적용하지 않습니다. JPQL 벌크 UPDATE나 직접 실행한 SQL은 Entity의 Auditing 경로를 거치지 않으므로 수정 시각도 해당 쿼리에서 함께 변경합니다.

### 검증

Auditing annotation이나 Bean 등록 자체를 검사하는 별도 테스트는 추가하지 않습니다. 업무 통합 테스트에서 시각이 결과에 영향을 주면 고정된 `Clock`을 사용하고 저장 후 다시 조회해 검증합니다. DB 시각 정밀도를 반영하며, 수정 후에도 생성 시각이 유지되는지 확인합니다. 벌크 변경은 수정 시각의 반영 여부를 함께 확인합니다.

## Repository 경계와 조회

- Repository 인터페이스와 구현 위치는 [아키텍처](architecture.md#repository-경계)를 따릅니다.
- Repository는 해당 업무가 소유하는 저장과 조회를 담당합니다. 업무 간 접근은 [아키텍처](architecture.md#업무-간-접근)를 따릅니다.
- 조회 입력, 업무 결과와 HTTP DTO의 구분은 [코드 스타일](code-style.md#입력과-반환-계약)을 따릅니다.
- 영속성 구현의 쿼리 객체나 provider 전용 타입을 유스케이스와 HTTP 계층으로 전파하지 않습니다.
- 테스트 편의만을 위한 Repository 인터페이스나 범용 Repository를 추가하지 않습니다.
- 단일 Repository 호출이 트랜잭션을 사용한다는 이유로 여러 호출의 원자성을 보장한다고 판단하지 않습니다.

### 구성과 분리

Repository는 소유 업무 안에서 기능별 데이터 접근 책임을 기준으로 구성하고 이름을 짓습니다. Entity 하나당 Repository 하나로 제한하거나 UseCase와 Repository를 1:1로 맞추지 않습니다.

| 구분 | 책임 | 이름 예시 |
| --- | --- | --- |
| 기본 Repository | 공통 저장, 기본 Entity 조회와 상태 변경에 필요한 잠금 조회 | `TripRepository` |
| 업무별 Repository | 특정 기능의 조회 조건, 정렬, 조인과 결과 매핑 | `TripSearchRepository` |

새 데이터 접근 메서드는 다음 순서로 배치합니다.

1. 해당 기능의 Repository가 있으면 그곳에 둡니다.
2. 공통 저장이나 기본 Entity 조회라면 기본 Repository에 둡니다.
3. 업무 고유의 조회가 모여 독립적인 책임을 이루면 별도 Repository로 분리합니다.

메서드 수, 쿼리 길이 또는 사용하는 기술만으로 분리하지 않습니다. 같은 쿼리를 여러 Repository에 복제하거나 조회와 변경을 기계적으로 나누지 않습니다.

UseCase와 협력 객체는 필요한 업무 Repository를 직접 사용합니다. 업무별 Repository를 기본 Repository에 다시 상속하거나 단순 위임으로 모으지 않습니다. 기본 Repository와 업무별 Repository가 모두 필요하면 함께 사용할 수 있습니다.

여행 검색을 별도 Repository로 분리한 가상 예시입니다. 실제 필요한 기술의 구현만 만듭니다.

```text
module/trip/
├── domain/
│   ├── TripRepository.kt
│   └── TripSearchRepository.kt
└── infra/persistence/
    ├── TripRepositoryAdapter.kt
    ├── TripSearchRepositoryAdapter.kt
    ├── jpa/
    │   └── TripJpaRepository.kt
    └── jdsl/
        └── TripSearchJdslRepository.kt
```

Repository를 분리해도 데이터 소유권과 트랜잭션 경계는 달라지지 않습니다. 여러 Repository를 사용하는 업무 흐름의 트랜잭션은 UseCase가 담당합니다.

### 기술별 구현

Repository Adapter는 업무 Repository 인터페이스를 구현하고 `jpa`, `jdsl`의 기술별 구현에 위임합니다. Spring Data JPA 인터페이스는 `infra/persistence/jpa`에 둡니다. Kotlin JDSL 쿼리 작성과 실행, 조회 제한과 잠금 설정은 `infra/persistence/jdsl`의 `*JdslRepository`에서 처리합니다. JDSL의 쿼리와 렌더링 타입을 업무 Repository 인터페이스나 UseCase로 전파하지 않습니다. `JpqlRenderContext`와 트랜잭션에 참여하는 공유 `EntityManager`는 [JpqlConfig](../../src/main/kotlin/com/ject/global/config/JpqlConfig.kt)에서 등록합니다.

하나의 Repository Adapter에서 Spring Data JPA와 Kotlin JDSL 구현을 함께 호출할 수 있습니다. 기술별 구현은 업무 Repository 인터페이스를 직접 구현하지 않으며 Command와 Query Repository로 분리하지 않습니다. 라이브러리는 실제 쿼리의 요구에 따라 도입합니다.

조회는 필요한 데이터와 연관관계의 접근 범위를 확인해 작성합니다. 연관관계를 순회하는 코드에서는 실제 SQL과 추가 조회 횟수를 확인합니다. 복잡한 조회를 ORM 관계 탐색으로 숨기지 않습니다. 별도 조회 기술을 도입할 때는 쿼리 복잡성, 매핑과 트랜잭션 참여 방식을 검토합니다.

### 메서드 계약

변경 메서드는 `closeIfOpen()`, `addParticipant()`처럼 대상과 변경 의도를 드러냅니다. `update()`, `changeStatus()`처럼 범위가 불분명한 변경 계약은 다른 업무에 공개하지 않습니다.

다른 업무에서 호출하는 변경 메서드의 KDoc에는 변경 대상, 호출 전 필요한 업무 검증, 변경 조건, 반환값과 실패 결과, 트랜잭션 요구사항을 명시합니다. 조건을 만족하지 않은 결과와 DB 오류를 구분합니다.

## 트랜잭션

`@Transactional`은 여러 작업을 하나의 업무 단위로 실행하는 경계에 둡니다. Spring 프록시를 거치지 않는 자기 호출이나 생성자로 직접 만든 객체의 호출로 트랜잭션을 검증하지 않습니다.

별도 트랜잭션 매니저, DataSource나 스레드를 사용하면 기존 트랜잭션에 참여하는지 확인합니다. 자동 설정 충돌을 추측해 매니저를 추가하거나 자동 설정을 제외하지 않습니다. 제외 기준은 [환경 설정](../operations/configuration.md#자동-설정-스케줄러와-필터)을 따릅니다.

JPA는 SQL 실행과 제약 위반이 flush나 commit 시점에 발생할 수 있습니다. 오류 변환과 후속 작업은 실제 실패 시점을 고려해 배치합니다. Repository 메서드가 반환됐다는 이유만으로 DB 반영이 완료됐다고 판단하지 않습니다.

DB 롤백이 외부 API 호출이나 다른 저장소의 변경까지 되돌리지는 않습니다. 트랜잭션 완료 전후의 부수 효과와 실패 결과를 구분합니다. 외부 부수 효과가 있는 유스케이스 전체를 멱등성 검토 없이 자동 재시도하지 않습니다.

### 예외: Repository 메서드의 트랜잭션

업무 실패로 응답하면서도 DB 변경은 반드시 남겨야 하는 경우와, 외부 API 호출을 사이에 둔 흐름에서 DB 트랜잭션을 열어 두지 않아야 하는 경우에만 UseCase가 아닌 단일 조건부 쿼리 메서드에 `@Transactional`을 둡니다. UseCase에 트랜잭션을 두면 실패 응답을 위해 던진 예외가 그 변경까지 롤백합니다. 이 경우 각 UPDATE는 조건부 UPDATE 한 번으로 끝나야 하며, 여러 변경을 하나로 묶어야 하는 흐름에는 쓰지 않습니다.

| 위치 | 변경 | 이유 |
| --- | --- | --- |
| [AuthSessionJpaRepository](../../src/main/kotlin/com/ject/module/auth/infra/persistence/jpa/AuthSessionJpaRepository.kt)의 `revokeIfActive` | 이미 사용된 Refresh Token이 다시 제출됐을 때의 로그인 세션 종료 | 401로 응답하면서도 세션 종료는 반영돼야 탈취된 토큰을 막을 수 있습니다. |
| [AppleRefreshTokenJpaRepository](../../src/main/kotlin/com/ject/module/auth/infra/persistence/jpa/AppleRefreshTokenJpaRepository.kt)의 `upsert`, `deleteByMemberIdAndEncryptedRefreshToken` | 애플 Refresh Token 저장·삭제 | [SocialLoginUseCase](../../src/main/kotlin/com/ject/module/auth/usecase/SocialLoginUseCase.kt)와 애플 연결 해제는 애플 토큰 API 호출을 사이에 두므로 DB 트랜잭션을 외부 호출 동안 열어 두지 않습니다. 각 쓰기는 조건부 쿼리 한 번이고, 하나가 실패해도 앞의 쓰기를 되돌릴 필요가 없습니다(다음 로그인에서 다시 저장합니다). |
| [MemberJpaRepository](../../src/main/kotlin/com/ject/module/member/infra/persistence/jpa/MemberJpaRepository.kt)의 `updateRegistrationTokenIssuedAtByIdAndStatus` | 가입 중 회원의 마지막 가입 전용 토큰 발급 시각 기록 | 위 애플 Refresh Token 저장과 같은 [SocialLoginUseCase](../../src/main/kotlin/com/ject/module/auth/usecase/SocialLoginUseCase.kt) 흐름이며, 제공자 호출을 마친 뒤 쓰고 가입 중 회원 생성이 유니크 제약 위반으로 실패하면 다시 조회해야 하므로 UseCase에 트랜잭션을 두지 않습니다. 발급 시각은 가입 전용 토큰을 응답하기 전에 커밋돼야 [가입 중 회원 주기 삭제](../operations/configuration.md#가입-중-회원-주기-삭제)가 그 회원 행을 지우지 않습니다. 조건부 UPDATE 한 번이고, 바뀐 행이 없으면 회원을 다시 조회합니다. |
| [ReferenceExchangeRateJpaRepository](../../src/main/kotlin/com/ject/module/exchangerate/infra/persistence/jpa/ReferenceExchangeRateJpaRepository.kt)의 `insertIfAbsent` | 고시 기관에서 받은 기준 환율 저장 | [GetReferenceExchangeRateUseCase](../../src/main/kotlin/com/ject/module/exchangerate/usecase/GetReferenceExchangeRateUseCase.kt)는 고시 기관 API 호출 뒤에 저장하므로 호출 동안 DB 트랜잭션을 열어 두지 않습니다. `INSERT ... ON CONFLICT DO NOTHING` 한 번으로 끝나며, 동시에 저장해도 한 행만 남고 늦은 요청은 오류 없이 받은 환율로 응답합니다. |

### 예외: 유니크 제약 위반 뒤 다시 조회하는 저장

같은 요청이 동시에 와서 늦은 요청이 유니크 제약 위반으로 실패할 때, 먼저 저장된 결과를 다시 조회해 응답해야 하는 경우에만 UseCase에 트랜잭션을 두지 않습니다. PostgreSQL은 오류가 난 트랜잭션에서 더 조회할 수 없기 때문입니다. 함께 저장할 변경은 `implement`의 협력 객체 메서드 하나에 `@Transactional`로 묶고, Repository Adapter가 SQLSTATE와 제약 이름으로 위반을 구분해 업무 예외로 바꿉니다. UseCase는 그 예외를 트랜잭션 밖에서 받아 새 조회로 결과를 찾습니다. 다른 제약 위반은 원래 실패를 유지합니다.

| 위치 | 변경 | 이유 |
| --- | --- | --- |
| [TripCreator](../../src/main/kotlin/com/ject/module/trip/implement/TripCreator.kt)의 `create` | 여행, 여행 생성 고유키와 관리자 참여 정보 저장 | 같은 고유키의 생성 요청이 동시에 오면 늦은 요청은 `uq_trip_idempotency_key` 위반으로 롤백되고, [CreateTripUseCase](../../src/main/kotlin/com/ject/module/trip/usecase/CreateTripUseCase.kt)가 새 조회로 먼저 만든 여행을 찾아 같은 회원이면 그 여행을 반환합니다. 초대 코드가 겹쳐 `uq_trip_invite_code` 위반이 나면 새 코드로 다시 저장합니다. |
| [ExpenseDraftCreator](../../src/main/kotlin/com/ject/module/expense/implement/ExpenseDraftCreator.kt)의 `create` | 지출 임시저장본과 지출 임시저장본 생성 고유키 저장 | 같은 고유키의 생성 요청이 동시에 오면 늦은 요청은 `uq_expense_draft_idempotency_key` 위반으로 롤백되고, [CreateExpenseDraftUseCase](../../src/main/kotlin/com/ject/module/expense/usecase/CreateExpenseDraftUseCase.kt)가 새 조회로 먼저 만든 지출 임시저장본을 찾아 같은 회원과 여행이면 그 지출 임시저장본을 반환합니다. 다시 조회할 때 지출 임시저장본이 이미 삭제됐으면 새로 저장하지 않고 409로 거절합니다. |

## 동시성과 제약조건

사전 조회는 경쟁 요청 사이의 중복이나 상태 변경을 막지 못합니다. 업무 규칙에 따라 DB 제약조건, 조건부 UPDATE, 낙관적 잠금이나 비관적 잠금으로 변경을 보호합니다. 적용 방식은 충돌 시 업무 결과와 재시도 조건을 확인해 결정합니다.

조건부 UPDATE가 업무 상태를 제한하면 조회 후 무조건 변경하는 코드로 대체하지 않습니다. 변경된 행 수와 실패 결과를 함께 처리합니다. 도메인 코드와 SQL 조건에 같은 규칙이 있으면 동일한 경계값과 상태 조합을 검증합니다.

## 오류 변환

DB 오류는 해당 업무에서 정의한 실패에 대응할 때만 변환합니다. 모든 무결성 오류를 중복으로 처리하거나 원인을 확인하지 않은 채 정상 결과로 바꾸지 않습니다.

제약 위반을 변환할 때는 원인 예외, SQLSTATE와 제약 이름 등 식별 근거를 확인합니다. 예를 들어 PostgreSQL의 `23505`는 유니크 제약 위반을 나타내지만, 어떤 업무의 중복인지는 해당 제약을 확인해야 합니다. 다른 SQL 오류는 원래 실패를 유지합니다.

유니크 제약 위반은 [violatedUniqueConstraint](../../src/main/kotlin/com/ject/global/persistence/DataIntegrityViolations.kt)로 위반한 제약 이름을 얻고, 업무의 Repository Adapter가 제약 이름별로 업무 예외로 바꿉니다. 같은 제약도 기능에 따라 다른 실패가 될 수 있으므로 제약 이름과 업무 오류를 전역에서 한꺼번에 대응시키지 않습니다. 비교할 이름은 migration에서 붙인 제약 이름 그대로 Adapter의 상수로 두고, 제약 이름을 바꾸면 상수도 함께 바꿉니다.

Hibernate의 PostgreSQL dialect는 영어 오류 메시지에서 제약 이름을 읽습니다. DB의 `lc_messages`가 영어가 아니면 제약 이름을 알 수 없어 변환하지 못하고 원래 실패를 유지하므로, 모든 환경의 DB는 오류 메시지를 영어로 설정합니다.

## 검증

검증 범위와 Testcontainers 사용은 [테스트 가이드](testing.md)를 따릅니다.

- 스키마와 Entity의 타입, nullability와 식별자 생성 전략이 일치하는지 확인합니다.
- 식별자 반환, nullable 값과 시각의 저장 후 조회 결과를 확인합니다.
- 여러 변경이 함께 커밋되거나 실패 시 롤백되는지 실제 DB에서 확인합니다.
- 제약 위반이 정해진 업무 실패로 변환되는지 확인합니다.
- 동시 INSERT와 상태 변경에서 제약조건이나 잠금이 업무 규칙을 보장하는지 확인합니다.
- 외부 연동 실패와 DB 커밋 실패 후 DB 상태와 부수 효과를 각각 확인합니다.
- 조회 시 실행되는 SQL과 연관관계 접근으로 인한 추가 조회를 확인합니다.

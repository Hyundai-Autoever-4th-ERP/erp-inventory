# ERP Inventory

## 창고와 재고 처리

창고 목록과 등록은 `GET`·`POST /api/inventory/warehouses`, 상세와 수정은 `GET`·`PATCH /api/inventory/warehouses/{warehouseId}`입니다. 아래 경로는 서비스 간 호출에 사용합니다.

| 업무 | POST 경로 | 확인할 값 |
| --- | --- | --- |
| 입고·직접 출고 | `/internal/inventory/inbounds` · `/internal/inventory/outbounds` | 직접 출고 수량은 현재고에서 예약 수량을 뺀 가용 재고 이내여야 합니다. |
| 예약 | `/internal/inventory/reservations` | 최초 성공은 201입니다. 같은 referenceNo·창고·품목별 수량으로 재시도하면 200과 기존 예약 상태를 반환합니다. |
| 확정·취소 | `/internal/inventory/reservations/{reservationId}/confirm` · `/internal/inventory/reservations/{reservationId}/cancel` | 예약 응답에서 받은 ID를 사용합니다. |

직접 출고와 예약에서 이미 처리한 번호의 창고나 품목별 수량을 바꾸면 409 `REFERENCE_NO_CONFLICT`입니다. 응답이 끊기면 원래 번호와 본문으로 재시도하세요.

[개발 서버 명세](https://cog-erp.duckdns.org/docs/inventory) · [통합 Swagger](https://cog-erp.duckdns.org/swagger-ui/index.html)

## 로컬 실행

JDK 25와 Docker가 필요합니다. 클론한 저장소에서 커밋 훅을 한 번 설정하세요.

```sh
git config --local core.hooksPath .githooks
```

로컬 DB를 켜고 앱을 실행하세요.

```sh
docker compose up -d
./gradlew bootRun
```

IntelliJ에서는 프로젝트 SDK와 Gradle JVM을 25로 설정하고 `InventoryApplication`을 실행합니다. Windows 터미널에서는 `.\gradlew.bat bootRun`을 사용합니다.

- 상태 확인 [Actuator Health](http://localhost:8083/actuator/health)
- API 문서 [Swagger UI](http://localhost:8083/swagger-ui/index.html)
- 테스트는 로컬 DB를 실행한 상태에서 `./gradlew test`로 확인합니다.

## 로컬 DB 접속

| 접속 항목 | 값 |
| --- | --- |
| 주소 | `localhost:15433` |
| 데이터베이스 | `inventory_db` |
| 사용자 | `inventory_app` |
| 로컬 비밀번호 | `inventory_local` |

`docker compose down`으로 종료해도 데이터는 볼륨에 남습니다.

처음 DB를 만들면 `warehouses` 테이블에 창고 5곳과 지점 80곳이 들어갑니다. 기존 로컬 DB는 앱을 실행하면 누락된 마스터가 추가됩니다.

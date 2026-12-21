# 기능 개발과 PR 리뷰 워크플로

백엔드 팀이 기능을 만들어 병합하기까지의 흐름을 정리합니다. 각 단계의 세부 기준은 [Git 작업 규칙](git-workflow.md), [API 문서 가이드](api-documentation.md), [이슈와 PR 작성 지침](issue-pr-writing.md), [ADR 작성](adr.md)과 [설계서 작성](design-documentation.md)을 따릅니다.

## 기능 개발 흐름

정책 확인부터 PR 생성까지는 다음 순서로 진행해요.

```mermaid
flowchart TD
    Policy{정책서의 정책 확정} -->|아니요| Ask[기획 팀에 확인]
    Ask --> Policy
    Policy -->|예| Design[설계서와 OpenAPI 명세 작성]
    Design --> Impl[구현과 테스트]
    Impl --> Decide{오래 남길 결정}
    Decide -->|예| ADR[ADR 작성]
    Decide -->|아니요| PR[PR 생성]
    ADR --> PR
```

- 정책이 불분명하면 구현하지 않고 기획 팀에 확인합니다. 정책서는 백엔드 팀이 임의로 정하지 않아요.
- 설계서와 OpenAPI 명세만 먼저 PR로 올릴지, 구현과 함께 올릴지는 작성자가 정합니다.
- 구현 전의 API는 OpenAPI 명세에 `x-implemented: false`를 붙여 먼저 쓰고, 구현하는 PR에서 표식을 지웁니다.
- 설계서는 머지 시점에 확정한 구조와 처리를 적습니다. 구현하면서 설계가 바뀌면 같은 PR에서 설계서도 고쳐요.
- 오래 남길 결정이 있으면 그 이유와 트레이드오프를 ADR에 적습니다. ADR은 처음 만드는 PR 안에서는 고칠 수 있고, 병합한 뒤에는 고치지 않아요. 결정이 바뀌면 새 ADR을 쓰고 이전 ADR에 `대체됨`을 적습니다.
- 코드 변경이 400줄을 넘으면 선행 PR 위에 다음 PR을 쌓습니다. 설계서, OpenAPI 명세, 테스트, 생성된 코드와 lock 파일은 400줄에 세지 않아요.

## PR 리뷰 흐름

PR을 열어 병합하기까지 작성자, 리뷰봇과 리뷰어는 다음 순서로 일해요.

```mermaid
sequenceDiagram
    participant Author as 작성자
    participant PR as PR
    participant Bot as 리뷰봇
    participant Human as 리뷰어

    Author->>PR: PR 생성 (왜 필요한가와 리뷰 포인트)
    PR->>Bot: PR 열림
    Bot->>PR: 코멘트 게시 (Approve 없음)
    Author->>PR: 코멘트 반영과 답글
    Human->>PR: 🔴🟡 리뷰 포인트 확인과 Approve
    Author->>PR: 모든 대화 해결 후 Squash merge
```

- PR 본문은 "왜 필요한가"로 시작하는 결정 문서입니다. 작성 기준은 [이슈와 PR 작성 지침](issue-pr-writing.md#pr-본문)을 따릅니다.
- 리뷰봇은 PR이 열릴 때 한 번 리뷰하고, push에는 다시 리뷰하지 않습니다. 다시 리뷰받으려면 PR 코멘트에 `/reviewbot review`만 써요. 스레드의 답글에 `/reviewbot <질문>`을 쓰면 그 지적만 다시 확인합니다. 전체 재리뷰는 비용이 크므로 필요할 때만 사용해요.
- 비즈니스 로직, 동시성, 스키마와 API 계약은 사람이 판단합니다. 리네임, 포맷팅과 테스트 추가는 리뷰봇의 코멘트로 확인해요. 리뷰봇은 Approve하지 않고, 병합은 사람이 합니다.
- 🔴 리뷰 포인트가 있는 PR에는 `🙏review-plz` 라벨을 붙이고 Reviewers를 지정해요. 이 PR은 작성자 외 팀원 1명의 Approve가 필요합니다.
- `🙏review-plz` 라벨이 없는 PR은 작성자가 직접 병합합니다. 병합한 내용의 책임은 Assignee가 져요.

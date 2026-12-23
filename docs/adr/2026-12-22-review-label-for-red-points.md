# 🔴 리뷰 포인트가 있는 PR은 리뷰 라벨을 요구하고 CI로 확인한다

2026-12-22, sangcci

## 배경

[pr-as-decision-document](2026-12-18-pr-as-decision-document.md)는 🔴 변경을 사람이 판단하도록 정했다. 그러나 `🙏review-plz` 라벨 기준은 API 계약, DB 스키마, 동시성 제어와 정산 금액 계산만 예로 들어, 다른 🔴 변경에도 라벨이 필요한지 분명하지 않았다.

## 결정

`리뷰 포인트`에 🔴이 하나라도 있으면 `🙏review-plz` 라벨과 작성자 외 팀원 1명의 Approve를 요구한다. 라벨이 없으면 CI 검사가 실패한다. 급한 PR은 `⏩skip-review` 라벨을 붙여 Approve 없이 병합할 수 있다.

## 근거

- [PR #324](https://github.com/JECT-Study/Billit-5th-Server/pull/324)는 🔴이 있었지만 라벨과 Approve 없이 병합됐다. 사례는 1건이다.
- 문서만 고치면 라벨을 빠뜨린 PR을 병합 전에 알 수 없다.
- 예외 없이 막으면 장애 대응처럼 리뷰를 기다릴 수 없는 PR도 병합하지 못한다. 라벨로 예외를 두면 리뷰 없이 병합한 PR을 나중에 찾을 수 있다.
- 출처: [Issue #326](https://github.com/JECT-Study/Billit-5th-Server/issues/326)

## 감수하는 점

- 작성자가 🔴을 쓰지 않거나 `🔴 [파일명:줄](링크)` 형식을 따르지 않으면 검사가 찾지 못한다.
- 검사는 라벨만 확인하고 Approve는 확인하지 않는다.

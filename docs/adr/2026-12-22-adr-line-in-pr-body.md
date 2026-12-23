# PR 본문에 ADR 링크나 쓰지 않는 이유를 적는다

2026-12-22, sangcci

## 배경

[adopt-adr](2026-12-18-adopt-adr.md)로 결정의 이유를 ADR에 남기기로 했다. 그러나 PR 템플릿은 오래 남길 결정에 ADR을 링크하라고만 안내해, ADR이 없는 PR에서 빠뜨린 것과 필요 없다고 판단한 것을 구분할 수 없다.

## 결정

PR 본문의 `한계와 트레이드오프`에 `ADR: <링크>`나 `ADR: 없음, <이유>`를 적는다. CI와 리뷰봇으로는 검사하지 않는다.

## 근거

- ADR을 도입한 뒤 한 작성자가 올린 PR 6건을 확인했다. [#322](https://github.com/JECT-Study/Billit-5th-Server/pull/322), [#324](https://github.com/JECT-Study/Billit-5th-Server/pull/324), [#331](https://github.com/JECT-Study/Billit-5th-Server/pull/331), [#333](https://github.com/JECT-Study/Billit-5th-Server/pull/333)의 4건은 ADR이 필요했지만 처음 올라왔을 때 없었다. 다른 작성자의 PR은 확인하지 않았다.
- #322는 시점 복구를 넣지 않았고, 같은 날 #331이 시점 복구를 도입했다. 판단이 바뀐 이유는 리뷰어가 ADR을 요청한 뒤에야 기록됐다.
- 리뷰어가 요청하자 #331과 #333에는 ADR이 추가됐다. 작성자가 PR을 만들 때 판단하면 이 요청을 기다리지 않아도 된다.
- ADR이 필요한지는 내용을 읽어야 판단할 수 있어, CI는 줄이 있는지만 확인할 수 있다.
- 이 줄이 누락을 줄이는지는 아직 측정하지 않았다. 도입한 뒤에도 ADR이 빠지면 리뷰봇의 검사를 다시 검토한다.
- 출처: [Issue #334](https://github.com/JECT-Study/Billit-5th-Server/issues/334)

## 감수하는 점

- ADR이 필요 없는 PR에도 한 줄을 더 쓴다.
- 이유가 맞는지는 리뷰어가 읽어야 알 수 있다.

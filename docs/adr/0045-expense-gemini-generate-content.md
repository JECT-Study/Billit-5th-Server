# 0045. Gemini는 상태를 남기지 않는 `generateContent`로 호출한다

2026-11-26, ghdtjdwn

## 배경

영수증 인식에 Gemini API를 쓰는데, 호출 방식에 따라 요청 내용이 Google 쪽에 저장될 수 있다.

## 결정

상태를 남기지 않는 `generateContent`를 쓰고 Interactions API는 쓰지 않는다. 구조화 출력은 JSON 스키마로 받는다.

## 근거

- Interactions API는 유료 등급에서도 요청 내용을 기본 55일 저장한다.
- `generateContent`는 계속 지원되는 방식이다.
- 출처: [서버 PR #82](https://github.com/JECT-Study/Billit-5th-Server/pull/82)

## 감수하는 점

Interactions API가 제공하는 기능은 쓰지 않는다.

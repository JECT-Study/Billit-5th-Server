# 토큰은 JWT로 발급하고 로그인 세션은 DB에 저장한다

2026-11-14, ghdtjdwn

## 배경

인증을 구현하면서 Access Token, Refresh Token, 가입 전용 토큰의 형식과 로그인 세션의 저장 위치를 정해야 했다.

## 결정

세 토큰을 JWT로 발급하고 로그인 세션은 DB에 저장한다.

## 근거

- 구현한 방식을 11/14 BE 회의에서 검토해 그대로 진행하기로 했다. 검토한 대안과 비교 수치는 남아 있지 않다.
- Redis 메모리 정리 정책과 세션 저장 위치는 이 회의에서 결론이 나지 않았다.
- 출처: [PR #2](https://github.com/JECT-Study/Billit-5th-Docs/pull/2)
- 세션 저장 위치의 후속 논의: [Issue #110](https://github.com/JECT-Study/Billit-5th-Docs/issues/110)

## 감수하는 점

대안과 비교한 근거가 없어, 세션 저장 위치를 다시 논의하면 이 결정을 근거 없이 뒤집게 된다.

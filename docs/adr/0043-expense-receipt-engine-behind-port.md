# 0043. 영수증 인식 엔진은 Port 뒤에 두어 바꿔도 API를 바꾸지 않는다

2026-11-26, ghdtjdwn

## 배경

영수증 인식은 외부 AI 엔진(Gemini)을 쓴다. 엔진이 바뀔 때 API와 업무 코드가 함께 바뀌지 않게 해야 했다.

## 결정

UseCase는 엔진 이름이 없는 `ReceiptRecognitionPort`만 안다. 지시문, 응답 스키마와 결과 변환은 엔진 Adapter에만 둔다. 엔진을 바꿔도 API, 인식 결과 모델과 오류 코드는 바꾸지 않는다.

## 근거

- 엔진을 바꿀 때 고칠 곳은 Adapter, Provider 설정과 설정 문서로 한정된다.
- Gemini 실패 때 다른 LLM을 대안으로 쓰는 방안은 MVP 뒤에 검토하기로 했다.
- 출처: [서버 PR #83](https://github.com/JECT-Study/Billit-5th-Server/pull/83)

## 감수하는 점

엔진을 바꿀 때 Adapter, Provider 설정과 설정 문서는 고쳐야 한다.

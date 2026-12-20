# 프로필 이미지는 만료되는 URL이 아니라 객체 키만 저장한다

2026-12-11, Juvvonk

## 배경

프로필 이미지는 비공개 Object Storage 버킷에 두고 1시간 동안 열 수 있는 URL로 보여 준다. 회원 행에 무엇을 저장할지 정해야 했다.

## 결정

`member.profile_image_key`에 객체 키만 저장하고, 이미지 URL은 조회할 때마다 1시간 동안 열 수 있게 만든다.

## 근거

- 만료되는 URL을 저장하면 1시간 뒤 쓸 수 없다.
- 만료되는 URL을 저장하는 안은 검토했고 채택하지 않았다. 다른 비교 자료는 없다.
- 출처: [Issue #57](https://github.com/JECT-Study/Billit-5th-Docs/issues/57)
- 설계서: [프로필 이미지](../design/user.md#프로필-이미지)

## 감수하는 점

이미지를 보여 줄 때마다 URL을 만들어야 한다.

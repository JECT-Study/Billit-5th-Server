package com.ject.module.trip.implement

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe

class TripInviteCodeGeneratorTest :
    FunSpec({
        test("초대 코드는 헷갈리는 문자를 뺀 영문 대문자와 숫자로 된 6자리다") {
            // given
            val generator = TripInviteCodeGenerator()

            // when
            val codes = List(1_000) { generator.generate() }

            // then
            codes.filterNot { it.matches(Regex("[A-HJKMNP-Z2-9]{6}")) }.shouldBeEmpty()
            codes.flatMap { it.toList() }.toSet() shouldBe TripInviteCodeGenerator.CHARACTERS.toSet()
        }

        test("이미 발급한 코드에 있는 헷갈리는 문자도 올바른 형식으로 본다") {
            TripInviteCodeGenerator.isWellFormed("0O1IL2") shouldBe true
            TripInviteCodeGenerator.isWellFormed("0O1IL") shouldBe false
            TripInviteCodeGenerator.isWellFormed("0O1IL-") shouldBe false
        }
    })

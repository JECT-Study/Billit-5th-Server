package com.ject.module.trip.usecase

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.ject.external.storage.ObjectStorage
import com.ject.external.storage.ObjectStorageException
import com.ject.external.storage.ObjectStorageFailureReason
import com.ject.external.storage.StorageAccessUrl
import com.ject.global.error.BusinessException
import com.ject.global.error.CommonErrorCode
import com.ject.module.expense.domain.ExpenseRepository
import com.ject.module.expense.usecase.DeleteExpenseUseCase
import com.ject.module.member.domain.MemberRepository
import com.ject.module.trip.domain.TripDetailResult
import com.ject.module.trip.domain.TripMemberRole
import com.ject.module.trip.domain.TripMemberStatus
import com.ject.module.trip.domain.TripRepository
import com.ject.module.trip.infra.client.ObjectStorageProfileImageUrlAdapter
import com.ject.module.trip.infra.client.UnavailableProfileImageUrlAdapter
import com.ject.module.trip.usecase.port.ProfileImageUrlPort
import com.ject.support.IntegrationTestSupport
import io.kotest.assertions.assertSoftly
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.net.URI
import java.time.Duration
import java.util.UUID

class GetTripDetailUseCaseTest : IntegrationTestSupport() {
    @Autowired
    private lateinit var getTripDetailUseCase: GetTripDetailUseCase

    @Autowired
    private lateinit var leaveTripUseCase: LeaveTripUseCase

    @Autowired
    private lateinit var joinTripUseCase: JoinTripUseCase

    @Autowired
    private lateinit var deleteExpenseUseCase: DeleteExpenseUseCase

    @Autowired
    private lateinit var tripRepository: TripRepository

    @Autowired
    private lateinit var memberRepository: MemberRepository

    @Autowired
    private lateinit var expenseRepository: ExpenseRepository

    @Autowired
    private lateinit var objectStorage: ObjectStorage

    private val memberIds = mutableListOf<Long>()
    private val tripIds = mutableListOf<Long>()

    init {
        afterEach {
            tripIds.forEach { id ->
                jdbc.update("DELETE FROM expense_share_amount WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM expense WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip_member WHERE trip_id = ?", id)
                jdbc.update("DELETE FROM trip WHERE id = ?", id)
            }
            tripIds.clear()
            memberIds.forEach { id -> jdbc.update("DELETE FROM member WHERE id = ?", id) }
            memberIds.clear()
        }

        test(
            "참여자는 관리자, 로그인 참여자, 비로그인 참여자, 나간 회원, 탈퇴 회원 순이고 나간 회원은 먼저 나간 순서로 '나간 회원 N', " +
                "탈퇴 회원은 먼저 탈퇴한 순서로 '탈퇴한 사용자 N'이 된다",
        ) {
            // given
            val adminId = createMember()
            val laterJoinedId = createMember()
            val earlierJoinedId = createMember()
            val laterLeftId = createMember()
            val earlierLeftId = createMember()
            val laterWithdrawnId = createMember(status = "WITHDRAWN", withdrawnAt = "2026-11-12T00:00:00Z")
            val earlierWithdrawnId = createMember(status = "WITHDRAWN", withdrawnAt = "2026-11-11T00:00:00Z")
            val tripId = createTrip()
            // 행 ID 순서와 기대 순서가 다르도록 뒤 순서의 참여자를 먼저 저장합니다.
            val laterWithdrawn = addTripMember(tripId, laterWithdrawnId, "도윤", role = "MEMBER", status = "WITHDRAWN")
            val earlierWithdrawn = addTripMember(tripId, earlierWithdrawnId, "시우", role = "MEMBER", status = "WITHDRAWN")
            val laterLeft = addTripMember(tripId, laterLeftId, "하준", role = "MEMBER", status = "LEFT", leftAt = "2026-11-10T00:00:00Z")
            val earlierLeft = addTripMember(tripId, earlierLeftId, "예준", role = "MEMBER", status = "LEFT", leftAt = "2026-11-09T00:00:00Z")
            val laterGuest = addTripMember(tripId, null, "지아", role = "MEMBER", status = "GUEST", createdAt = "2026-11-08T00:00:00Z")
            val earlierGuest = addTripMember(tripId, null, "서연", role = "MEMBER", status = "GUEST", createdAt = "2026-11-07T00:00:00Z")
            val laterJoined =
                addTripMember(tripId, laterJoinedId, "지훈", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-06T00:00:00Z")
            val earlierJoined =
                addTripMember(tripId, earlierJoinedId, "수아", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-05T00:00:00Z")
            val admin = addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")

            // when
            val result = getTripDetailUseCase.get(laterJoinedId, tripId)

            // then
            assertSoftly {
                result.participants shouldBe
                    listOf(
                        participant(admin, adminId, "민지", TripMemberRole.ADMIN, TripMemberStatus.MEMBER),
                        participant(earlierJoined, earlierJoinedId, "수아", TripMemberRole.MEMBER, TripMemberStatus.MEMBER),
                        participant(laterJoined, laterJoinedId, "지훈", TripMemberRole.MEMBER, TripMemberStatus.MEMBER),
                        participant(earlierGuest, null, "서연", TripMemberRole.MEMBER, TripMemberStatus.GUEST),
                        participant(laterGuest, null, "지아", TripMemberRole.MEMBER, TripMemberStatus.GUEST),
                        participant(earlierLeft, earlierLeftId, "나간 회원 1", TripMemberRole.MEMBER, TripMemberStatus.LEFT),
                        participant(laterLeft, laterLeftId, "나간 회원 2", TripMemberRole.MEMBER, TripMemberStatus.LEFT),
                        participant(earlierWithdrawn, null, "탈퇴한 사용자 1", TripMemberRole.MEMBER, TripMemberStatus.WITHDRAWN),
                        participant(laterWithdrawn, null, "탈퇴한 사용자 2", TripMemberRole.MEMBER, TripMemberStatus.WITHDRAWN),
                    )
                result.registeredMemberCount shouldBe 5
                result.myRole shouldBe TripMemberRole.MEMBER
            }
        }

        test("먼저 나간 회원이 나간 뒤 탈퇴했으면 '탈퇴한 사용자 N'이 되고 뒤에 나간 회원의 '나간 회원 N' 번호는 바뀌지 않는다") {
            // given
            val adminId = createMember()
            val leftThenWithdrawnId = createMember(status = "WITHDRAWN", withdrawnAt = "2026-11-12T00:00:00Z")
            val laterLeftId = createMember()
            val tripId = createTrip()
            val admin = addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            // 탈퇴는 나간 시각을 지우지 않으므로 나간 뒤 탈퇴한 회원의 행에는 나간 시각이 남습니다.
            val leftThenWithdrawn =
                addTripMember(tripId, leftThenWithdrawnId, "예준", role = "MEMBER", status = "WITHDRAWN", leftAt = "2026-11-09T00:00:00Z")
            jdbc.update("UPDATE trip_member SET trip_nickname = NULL WHERE id = ?", leftThenWithdrawn)
            val laterLeft = addTripMember(tripId, laterLeftId, "하준", role = "MEMBER", status = "LEFT", leftAt = "2026-11-10T00:00:00Z")

            // when
            val result = getTripDetailUseCase.get(adminId, tripId)

            // then
            result.participants shouldBe
                listOf(
                    participant(admin, adminId, "민지", TripMemberRole.ADMIN, TripMemberStatus.MEMBER),
                    participant(laterLeft, laterLeftId, "나간 회원 2", TripMemberRole.MEMBER, TripMemberStatus.LEFT),
                    participant(leftThenWithdrawn, null, "탈퇴한 사용자 1", TripMemberRole.MEMBER, TripMemberStatus.WITHDRAWN),
                )
        }

        test("나간 회원이 다시 참여하면 나가기 전에 쓰던 여행방 닉네임으로 돌아가고 뒤에 나간 회원의 번호가 당겨진다") {
            // given
            val adminId = createMember()
            val rejoiningId = createMember()
            val laterLeftId = createMember()
            val tripId = createTrip(status = "UNCONFIRMED")
            val inviteCode = "R${tripId.toString().padStart(5, '0').takeLast(5)}"
            jdbc.update("UPDATE trip SET invite_code = ? WHERE id = ?", inviteCode, tripId)
            val admin = addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            val rejoining =
                addTripMember(tripId, rejoiningId, "지훈", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-02T00:00:00Z")
            val laterLeft =
                addTripMember(tripId, laterLeftId, "하준", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-03T00:00:00Z")
            leaveTripUseCase.leave(rejoiningId, tripId)
            leaveTripUseCase.leave(laterLeftId, tripId)
            val namesBeforeRejoin = getTripDetailUseCase.get(adminId, tripId).participants.associate { it.tripMemberId to it.tripNickname }

            // when
            joinTripUseCase.join(rejoiningId, inviteCode, "새닉네임")

            // then
            val result = getTripDetailUseCase.get(adminId, tripId)
            assertSoftly {
                namesBeforeRejoin shouldBe mapOf(admin to "민지", rejoining to "나간 회원 1", laterLeft to "나간 회원 2")
                result.participants shouldBe
                    listOf(
                        participant(admin, adminId, "민지", TripMemberRole.ADMIN, TripMemberStatus.MEMBER),
                        participant(rejoining, rejoiningId, "지훈", TripMemberRole.MEMBER, TripMemberStatus.MEMBER),
                        participant(laterLeft, laterLeftId, "나간 회원 1", TripMemberRole.MEMBER, TripMemberStatus.LEFT),
                    )
            }
        }

        test("여행이 없거나 삭제됐으면 404, 참여하지 않았거나 나간 회원이면 403으로 거절한다") {
            // given
            val adminId = createMember()
            val leftMemberId = createMember()
            val outsiderId = createMember()
            val tripId = createTrip()
            addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            addTripMember(tripId, leftMemberId, "하준", role = "MEMBER", status = "LEFT", leftAt = "2026-11-10T00:00:00Z")
            val deletedTripId = createTrip(deletedAt = "2026-11-10T00:00:00Z")
            addTripMember(deletedTripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            val missingTripId = tripId + 1_000_000

            // when
            val failures =
                mapOf(
                    "없는 여행" to shouldThrow<BusinessException> { getTripDetailUseCase.get(adminId, missingTripId) },
                    "삭제된 여행" to shouldThrow<BusinessException> { getTripDetailUseCase.get(adminId, deletedTripId) },
                    "참여하지 않은 회원" to shouldThrow<BusinessException> { getTripDetailUseCase.get(outsiderId, tripId) },
                    "나간 회원" to shouldThrow<BusinessException> { getTripDetailUseCase.get(leftMemberId, tripId) },
                )

            // then
            failures.mapValues { it.value.errorCode } shouldBe
                mapOf(
                    "없는 여행" to CommonErrorCode.NOT_FOUND,
                    "삭제된 여행" to CommonErrorCode.NOT_FOUND,
                    "참여하지 않은 회원" to CommonErrorCode.FORBIDDEN,
                    "나간 회원" to CommonErrorCode.FORBIDDEN,
                )
        }

        test("참여자별 누적액은 결제 날짜가 여행 기간 밖인 지출과 외화 지출까지 저장한 원화 부담액을 모두 더하고, 나간 회원과 탈퇴 회원의 부담액도 담는다") {
            // given
            val adminId = createMember()
            val memberId = createMember()
            val leftMemberId = createMember()
            val withdrawnMemberId = createMember(status = "WITHDRAWN", withdrawnAt = "2026-11-12T00:00:00Z")
            // 여행 기간은 2026-11-05부터 2026-11-07까지입니다.
            val tripId = createTrip()
            val admin = addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            val member = addTripMember(tripId, memberId, "지훈", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-02T00:00:00Z")
            val guest = addTripMember(tripId, null, "서연", role = "MEMBER", status = "GUEST")
            val left = addTripMember(tripId, leftMemberId, "하준", role = "MEMBER", status = "LEFT", leftAt = "2026-11-10T00:00:00Z")
            val withdrawn = addTripMember(tripId, withdrawnMemberId, "도윤", role = "MEMBER", status = "WITHDRAWN")
            // 여행 전 30,000원을 민지, 지훈과 서연이 10,000원씩 부담합니다.
            val beforeTrip = insertExpense(tripId, admin, amount = 30000, krwAmount = 30000, paidDate = "2026-11-01")
            insertShareAmount(tripId, beforeTrip, admin, amount = 10000, krwAmount = 10000)
            insertShareAmount(tripId, beforeTrip, member, amount = 10000, krwAmount = 10000)
            insertShareAmount(tripId, beforeTrip, guest, amount = 10000, krwAmount = 10000)
            // 여행 중 10.00달러(환율 1,380.55원, 13,806원)를 민지 3.34달러(4,611원), 하준 3.33달러(4,598원), 도윤 3.33달러(4,597원)로 부담합니다.
            val duringTrip =
                insertExpense(
                    tripId,
                    admin,
                    amount = 1000,
                    krwAmount = 13806,
                    currency = "USD",
                    exchangeRate = "1380.55",
                    paidDate = "2026-11-06",
                )
            insertShareAmount(tripId, duringTrip, admin, amount = 334, krwAmount = 4611)
            insertShareAmount(tripId, duringTrip, left, amount = 333, krwAmount = 4598)
            insertShareAmount(tripId, duringTrip, withdrawn, amount = 333, krwAmount = 4597)
            // 여행 뒤 9,000원을 민지 3,000원, 하준 6,000원으로 부담합니다.
            val afterTrip = insertExpense(tripId, admin, amount = 9000, krwAmount = 9000, paidDate = "2026-11-20")
            insertShareAmount(tripId, afterTrip, admin, amount = 3000, krwAmount = 3000)
            insertShareAmount(tripId, afterTrip, left, amount = 6000, krwAmount = 6000)

            // when
            val result = getTripDetailUseCase.get(memberId, tripId)

            // then
            result.participants.associate { it.tripMemberId to it.shareAmountKrw } shouldBe
                mapOf(
                    admin to BigDecimal("17611.00"),
                    member to BigDecimal("10000.00"),
                    guest to BigDecimal("10000.00"),
                    left to BigDecimal("10598.00"),
                    withdrawn to BigDecimal("4597.00"),
                )
        }

        test("삭제한 지출의 부담액은 참여자별 누적액에서 빠진다") {
            // given
            val adminId = createMember()
            val memberId = createMember()
            val tripId = createTrip()
            val admin = addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            val member = addTripMember(tripId, memberId, "지훈", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-02T00:00:00Z")
            val guest = addTripMember(tripId, null, "서연", role = "MEMBER", status = "GUEST")
            // 남는 지출 12,000원은 민지 4,000원, 지훈 8,000원으로 부담합니다.
            val kept = insertExpense(tripId, admin, amount = 12000, krwAmount = 12000, paidDate = "2026-11-05")
            insertShareAmount(tripId, kept, admin, amount = 4000, krwAmount = 4000)
            insertShareAmount(tripId, kept, member, amount = 8000, krwAmount = 8000)
            // 삭제할 지출 15,000원은 민지, 지훈과 서연이 5,000원씩 부담합니다.
            val deleted = insertExpense(tripId, admin, amount = 15000, krwAmount = 15000, paidDate = "2026-11-06")
            insertShareAmount(tripId, deleted, admin, amount = 5000, krwAmount = 5000)
            insertShareAmount(tripId, deleted, member, amount = 5000, krwAmount = 5000)
            insertShareAmount(tripId, deleted, guest, amount = 5000, krwAmount = 5000)
            deleteExpenseUseCase.delete(adminId, tripId, deleted)

            // when
            val result = getTripDetailUseCase.get(memberId, tripId)

            // then
            result.participants.associate { it.tripMemberId to it.shareAmountKrw } shouldBe
                mapOf(
                    admin to BigDecimal("4000.00"),
                    member to BigDecimal("8000.00"),
                    guest to BigDecimal("0.00"),
                )
        }

        test("참여 중인 관리자와 로그인 참여자는 등록한 프로필 이미지를 1시간 동안 여는 주소를 받고, 프로필 이미지가 없는 회원, 비로그인 참여자, 나간 회원과 탈퇴 회원은 null을 받는다") {
            // given
            val adminId = createMember(profileImageKey = "profile-images/admin.png")
            val memberId = createMember(profileImageKey = "profile-images/member.png")
            val noImageId = createMember()
            val leftMemberId = createMember(profileImageKey = "profile-images/left.png")
            val withdrawnMemberId =
                createMember(status = "WITHDRAWN", withdrawnAt = "2026-11-12T00:00:00Z", profileImageKey = "profile-images/withdrawn.png")
            val tripId = createTrip()
            val admin = addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            val member = addTripMember(tripId, memberId, "지훈", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-05T00:00:00Z")
            val noImage = addTripMember(tripId, noImageId, "수아", role = "MEMBER", status = "MEMBER", joinedAt = "2026-11-06T00:00:00Z")
            val guest = addTripMember(tripId, null, "서연", role = "MEMBER", status = "GUEST")
            val left = addTripMember(tripId, leftMemberId, "하준", role = "MEMBER", status = "LEFT", leftAt = "2026-11-10T00:00:00Z")
            val withdrawn = addTripMember(tripId, withdrawnMemberId, "도윤", role = "MEMBER", status = "WITHDRAWN")

            // when
            val result = getTripDetailUseCase.get(noImageId, tripId)

            // then
            val urls = result.participants.associate { it.tripMemberId to it.profileImageUrl?.let(URI::create) }
            assertSoftly {
                urls.mapValues { it.value?.path } shouldBe
                    mapOf(
                        admin to "/$STORAGE_BUCKET/profile-images/admin.png",
                        member to "/$STORAGE_BUCKET/profile-images/member.png",
                        noImage to null,
                        guest to null,
                        left to null,
                        withdrawn to null,
                    )
                urls
                    .getValue(admin)
                    .shouldNotBeNull()
                    .query
                    .split("&") shouldContain "X-Amz-Expires=3600"
            }
        }

        test("저장소가 프로필 이미지 주소의 서명에 실패하면 그 참여자만 null을 받고 여행 상세는 조회되며, 객체 키와 원인 메시지 없이 원인 예외 종류를 WARN 로그로 남긴다") {
            // given
            val adminId = createMember(profileImageKey = "profile-images/broken.png")
            val memberId = createMember(profileImageKey = "profile-images/member.png")
            val tripId = createTrip()
            val admin = addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            val member = addTripMember(tripId, memberId, "지훈", role = "MEMBER", status = "MEMBER")
            val failingStorage =
                object : ObjectStorage by objectStorage {
                    override fun createDownloadUrl(
                        key: String,
                        expiresIn: Duration,
                    ): StorageAccessUrl {
                        if (key == "profile-images/broken.png") {
                            throw ObjectStorageException(
                                reason = ObjectStorageFailureReason.UNKNOWN,
                                operation = "createDownloadUrl",
                                statusCode = null,
                                serviceCode = null,
                                requestId = null,
                                cause = RuntimeException("서명 실패 profile-images/broken.png", IllegalStateException("자격증명 secret-value")),
                            )
                        }
                        return objectStorage.createDownloadUrl(key, expiresIn)
                    }
                }
            val useCase = getTripDetailUseCase(ObjectStorageProfileImageUrlAdapter(failingStorage))

            // when
            val (result, warnings) = captureWarnings(ObjectStorageProfileImageUrlAdapter::class.java) { useCase.get(memberId, tripId) }

            // then
            val urls = result.participants.associate { it.tripMemberId to it.profileImageUrl?.let { url -> URI.create(url).path } }
            assertSoftly {
                urls shouldBe mapOf(admin to null, member to "/$STORAGE_BUCKET/profile-images/member.png")
                warnings.map { it.formattedMessage } shouldBe
                    listOf("event=participant_profile_image_url_failed reason=UNKNOWN rootCauseType=java.lang.IllegalStateException")
                warnings.map { it.throwableProxy } shouldBe listOf(null)
            }
        }

        test("오브젝트 스토리지를 끈 환경이면 프로필 이미지를 등록한 참여자도 null을 받고 여행 상세는 조회되며, 객체 키 없이 WARN 로그를 남긴다") {
            // given
            val adminId = createMember(profileImageKey = "profile-images/admin.png")
            val tripId = createTrip()
            val admin = addTripMember(tripId, adminId, "민지", role = "ADMIN", status = "MEMBER")
            val guest = addTripMember(tripId, null, "서연", role = "MEMBER", status = "GUEST")
            val useCase = getTripDetailUseCase(UnavailableProfileImageUrlAdapter())

            // when
            val (result, warnings) = captureWarnings(UnavailableProfileImageUrlAdapter::class.java) { useCase.get(adminId, tripId) }

            // then
            assertSoftly {
                result.participants.associate { it.tripMemberId to it.profileImageUrl } shouldBe mapOf(admin to null, guest to null)
                warnings.map { it.formattedMessage } shouldBe listOf("event=participant_profile_image_url_failed reason=STORAGE_DISABLED")
            }
        }
    }

    /** 프로필 이미지 주소를 만드는 구현만 바꾼 UseCase입니다. Spring 프록시를 거치지 않으므로 트랜잭션 없이 각 조회가 따로 실행됩니다. */
    private fun getTripDetailUseCase(profileImageUrlPort: ProfileImageUrlPort) =
        GetTripDetailUseCase(tripRepository, memberRepository, expenseRepository, profileImageUrlPort)

    /** [loggerClass]의 로거가 [block] 실행 중 남긴 WARN 로그를 결과와 함께 돌려줍니다. */
    private fun <T> captureWarnings(
        loggerClass: Class<*>,
        block: () -> T,
    ): Pair<T, List<ILoggingEvent>> {
        val logger = LoggerFactory.getLogger(loggerClass) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            val result = block()
            return result to appender.list.filter { it.level == Level.WARN }
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }

    private fun participant(
        tripMemberId: Long,
        memberId: Long?,
        tripNickname: String,
        role: TripMemberRole,
        status: TripMemberStatus,
    ) = TripDetailResult.Participant(
        tripMemberId = tripMemberId,
        memberId = memberId,
        tripNickname = tripNickname,
        role = role,
        participantStatus = status,
        shareAmountKrw = BigDecimal("0.00"),
        profileImageUrl = null,
    )

    private fun createMember(
        status: String = "ACTIVE",
        withdrawnAt: String? = null,
        profileImageKey: String? = null,
    ): Long {
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO member (social_provider, status, withdrawn_at, profile_image_key, created_at, updated_at) " +
                        "VALUES ('GOOGLE', ?::member_status, ?::timestamptz, ?, now(), now()) RETURNING id",
                    Long::class.java,
                    status,
                    withdrawnAt,
                    profileImageKey,
                ),
            )
        memberIds.add(id)
        return id
    }

    private fun createTrip(
        deletedAt: String? = null,
        status: String = "CONFIRMED",
    ): Long {
        val key = UUID.randomUUID()
        val id =
            checkNotNull(
                jdbc.queryForObject(
                    "INSERT INTO trip (name, start_date, end_date, country_code, base_currency, member_capacity, status, " +
                        "invite_code, idempotency_key, deleted_at, created_at, updated_at) " +
                        "VALUES ('도쿄 여행', '2026-11-05', '2026-11-07', 'JP', 'JPY', 10, ?::trip_status, ?, ?, ?::timestamptz, " +
                        "now(), now()) RETURNING id",
                    Long::class.java,
                    status,
                    key.toString().replace("-", "").take(20),
                    key,
                    deletedAt,
                ),
            )
        tripIds.add(id)
        return id
    }

    private fun addTripMember(
        tripId: Long,
        memberId: Long?,
        tripNickname: String,
        role: String,
        status: String,
        joinedAt: String? = null,
        leftAt: String? = null,
        createdAt: String = "2026-11-01T00:00:00Z",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO trip_member (trip_id, member_id, trip_nickname, role, status, joined_at, left_at, created_at, updated_at) " +
                    "VALUES (?, ?, ?, ?::trip_member_role, ?::trip_member_status, ?::timestamptz, ?::timestamptz, ?::timestamptz, now()) " +
                    "RETURNING id",
                Long::class.java,
                tripId,
                memberId,
                tripNickname,
                role,
                status,
                joinedAt,
                leftAt,
                createdAt,
            ),
        )

    /** [tripMemberId]가 기록하고 결제한 지출을 바로 넣습니다. [amount]는 결제 통화의 최소 단위 값이고 [krwAmount]는 원화 환산액입니다. */
    private fun insertExpense(
        tripId: Long,
        tripMemberId: Long,
        amount: Long,
        krwAmount: Long,
        paidDate: String,
        currency: String = "KRW",
        exchangeRate: String = "1",
    ): Long =
        checkNotNull(
            jdbc.queryForObject(
                "INSERT INTO expense (trip_id, idempotency_key, name, split_type, original_amount, discount_amount, amount, currency, " +
                    "paid_date, payer_trip_member_id, created_by_trip_member_id, payment_method, exchange_rate, exchange_rate_source, " +
                    "krw_amount, created_at, updated_at) " +
                    "VALUES (?, ?, '식사', 'EQUAL', ?, 0, ?, ?, ?::date, ?, ?, 'CARD', ?::numeric, 'MANUAL', ?, now(), now()) RETURNING id",
                Long::class.java,
                tripId,
                UUID.randomUUID(),
                amount,
                amount,
                currency,
                paidDate,
                tripMemberId,
                tripMemberId,
                exchangeRate,
                krwAmount,
            ),
        )

    private fun insertShareAmount(
        tripId: Long,
        expenseId: Long,
        tripMemberId: Long,
        amount: Long,
        krwAmount: Long,
    ) {
        jdbc.update(
            "INSERT INTO expense_share_amount (expense_id, trip_id, trip_member_id, amount, krw_amount, created_at, updated_at) " +
                "VALUES (?, ?, ?, ?, ?, now(), now())",
            expenseId,
            tripId,
            tripMemberId,
            amount,
            krwAmount,
        )
    }

    companion object {
        /** IntegrationTestSupport가 S3Mock에 만든 버킷입니다. 경로 방식 주소라 URL 경로가 버킷 이름으로 시작합니다. */
        private const val STORAGE_BUCKET = "billit-test"
    }
}

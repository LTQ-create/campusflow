package com.campusflow.service;

import com.campusflow.dto.CancelResultDTO;
import com.campusflow.dto.EnrollResultDTO;
import com.campusflow.dto.Result;
import com.campusflow.dto.UserDTO;
import com.campusflow.dto.WaitlistResultDTO;
import com.campusflow.mapper.ActivityMapper;
import com.campusflow.mapper.RegistrationStateLogMapper;
import com.campusflow.service.impl.RegistrationServiceImpl;
import com.campusflow.utils.RedisIdWorker;
import com.campusflow.utils.UserHolder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class RegistrationServiceTest {

    @Mock
    private StringRedisTemplate stringRedisTemplate;

    @Mock
    private ZSetOperations<String, String> zSetOperations;

    @Mock
    private DefaultRedisScript<Long> enrollScript;

    @Mock
    private DefaultRedisScript<Long> waitlistJoinScript;

    @Mock
    private DefaultRedisScript<Long> waitlistLeaveScript;

    @Mock
    private DefaultRedisScript<Long> cancelEnrollScript;

    @Mock
    private RedisIdWorker redisIdWorker;

    @Mock
    private RegistrationStateLogMapper stateLogMapper;

    @Mock
    private ActivityMapper activityMapper;

    private RegistrationServiceImpl registrationService;

    @BeforeEach
    void setUp() {
        registrationService = new RegistrationServiceImpl(
                stringRedisTemplate,
                enrollScript,
                waitlistJoinScript,
                waitlistLeaveScript,
                cancelEnrollScript,
                redisIdWorker,
                stateLogMapper,
                activityMapper
        );
        UserHolder.saveUser(UserDTO.builder()
                .id(100L)
                .username("stu_li")
                .realName("李天麒")
                .role("STUDENT")
                .college("CS")
                .status(1)
                .build());
    }

    @AfterEach
    void tearDown() {
        UserHolder.removeUser();
    }

    @Test
    void enrollShouldReturnOkAndMapLuaErrors() {
        when(redisIdWorker.nextId("reg")).thenReturn(9001L);
        when(stringRedisTemplate.execute(eq(enrollScript), anyList(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(1L, 0L, -1L, -2L, -3L, -4L, -5L);

        Result ok = registrationService.enroll(1L);
        assertTrue(ok.getSuccess());
        EnrollResultDTO dto = (EnrollResultDTO) ok.getData();
        assertEquals(9001L, dto.getRegistrationId());
        assertEquals("ENROLLED", dto.getStatus());

        assertFail(registrationService.enroll(1L), "名额已抢光");
        assertFail(registrationService.enroll(1L), "活动或资源不存在");
        assertFail(registrationService.enroll(1L), "不在开放报名时间窗口内或未发布");
        assertFail(registrationService.enroll(1L), "不满足报名资格或已被列入黑名单");
        assertFail(registrationService.enroll(1L), "不能重复报名");
        assertFail(registrationService.enroll(1L), "您已在候补队列中");
    }

    @Test
    void joinWaitlistShouldReturnRankAndMapErrors() {
        when(redisIdWorker.nextId("reg")).thenReturn(9002L);
        when(stringRedisTemplate.opsForZSet()).thenReturn(zSetOperations);
        when(zSetOperations.zCard("cf:act:waitlist:2")).thenReturn(5L);
        when(stringRedisTemplate.execute(eq(waitlistJoinScript), anyList(), any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(3L, -6L, -7L, -8L);

        Result ok = registrationService.joinWaitlist(2L);
        assertTrue(ok.getSuccess());
        WaitlistResultDTO dto = (WaitlistResultDTO) ok.getData();
        assertEquals(3L, dto.getRank());
        assertEquals(5L, dto.getTotalWaitlist());

        assertFail(registrationService.joinWaitlist(2L), "该活动未开启候补队列");
        assertFail(registrationService.joinWaitlist(2L), "当前仍有剩余名额，请直接报名");
        assertFail(registrationService.joinWaitlist(2L), "候补队列已满");
    }

    @Test
    void leaveWaitlistAndCancelEnrollmentShouldMapOutcomes() {
        when(stringRedisTemplate.execute(eq(waitlistLeaveScript), anyList(), any(), any(), any()))
                .thenReturn(1L, 0L);

        Result left = registrationService.leaveWaitlist(2L);
        assertTrue(left.getSuccess());
        assertEquals("WAITLIST_LEFT", ((CancelResultDTO) left.getData()).getAction());
        assertFail(registrationService.leaveWaitlist(2L), "您当前不在该活动的候补队列中");

        when(stringRedisTemplate.execute(eq(cancelEnrollScript), anyList(), any(), any(), any()))
                .thenReturn(2L, 1L, 0L);

        Result promote = registrationService.cancelEnrollment(2L);
        assertTrue(promote.getSuccess());
        assertEquals("CANCELLED_PROMOTE_TRIGGERED", ((CancelResultDTO) promote.getData()).getAction());

        Result released = registrationService.cancelEnrollment(2L);
        assertTrue(released.getSuccess());
        assertEquals("CANCELLED_STOCK_RELEASED", ((CancelResultDTO) released.getData()).getAction());

        assertFail(registrationService.cancelEnrollment(2L), "您尚未成功报名该活动");
    }

    private void assertFail(Result res, String expectedMsg) {
        assertFalse(res.getSuccess());
        assertEquals(expectedMsg, res.getErrorMsg());
    }
}

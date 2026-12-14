package com.campusflow.stream;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Redis Stream 消息分发器（确保通过 Spring AOP 代理调用 @Transactional 落库方法）
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class StreamMessageDispatcher {

    private final StreamPersistenceService persistenceService;

    public void dispatchEnrollMessage(Map<Object, Object> body) {
        String eventType = str(body.get("eventType"));
        if ("ENROLL".equals(eventType)) {
            persistenceService.handleEnroll(body);
        } else if ("CANCEL_RELEASE".equals(eventType)) {
            persistenceService.handleCancelRelease(body);
        } else {
            log.warn("Unknown enroll stream eventType={}", eventType);
        }
    }

    public void dispatchWaitlistMessage(Map<Object, Object> body) {
        String eventType = str(body.get("eventType"));
        if ("WAITLIST_JOIN".equals(eventType)) {
            persistenceService.handleWaitlistJoin(body);
        } else if ("WAITLIST_LEAVE".equals(eventType)) {
            persistenceService.handleWaitlistLeave(body);
        } else if ("PROMOTE_TRIGGER".equals(eventType)) {
            persistenceService.handlePromoteTrigger(body);
        } else {
            log.warn("Unknown waitlist stream eventType={}", eventType);
        }
    }

    private String str(Object obj) {
        return obj != null ? String.valueOf(obj) : "";
    }
}

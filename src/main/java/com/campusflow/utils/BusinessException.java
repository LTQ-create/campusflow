package com.campusflow.utils;

/**
 * 业务异常（黑马点评规范：统一由 WebExceptionAdvice 捕获并转为 Result.fail）
 */
public class BusinessException extends RuntimeException {

    public BusinessException(String message) {
        super(message);
    }
}

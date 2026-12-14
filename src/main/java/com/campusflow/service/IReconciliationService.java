package com.campusflow.service;

import com.campusflow.dto.Result;

public interface IReconciliationService {

    Result checkConsistency(Long activityId);
}

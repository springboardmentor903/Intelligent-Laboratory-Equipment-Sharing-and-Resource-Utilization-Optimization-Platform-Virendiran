package com.labresource.platform.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
public class UtilizationSnapshotScheduler {
    private static final Logger log=LoggerFactory.getLogger(UtilizationSnapshotScheduler.class);
    private final UtilizationAnalyticsService analytics;
    public UtilizationSnapshotScheduler(UtilizationAnalyticsService analytics){this.analytics=analytics;}

    @Scheduled(cron="0 30 0 * * *",zone="${app.platform-time-zone:Asia/Kolkata}")
    public void snapshotYesterdayAndBackfill(){try{analytics.snapshotPreviousAndBackfill();log.info("UTILIZATION_SNAPSHOTS_UPDATED range_days=90");}catch(Exception e){log.error("UTILIZATION_SNAPSHOT_JOB_FAILED reason={}",e.getMessage(),e);}}
}

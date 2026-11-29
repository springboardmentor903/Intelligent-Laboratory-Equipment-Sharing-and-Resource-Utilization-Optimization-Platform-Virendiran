package com.labresource.platform.auth;

import java.time.OffsetDateTime;

public record TimeReleasedEvent(long equipmentId,OffsetDateTime startTime,OffsetDateTime endTime) { }

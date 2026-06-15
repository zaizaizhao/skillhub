package com.iflytek.skillhub.dto.cli;

import java.time.Instant;
import java.util.List;

public record CliDiscoverItemResponse(
        String namespace,
        String slug,
        String displayName,
        String summary,
        String ownerId,
        String ownerDisplayName,
        String visibility,
        String status,
        String publishedVersion,
        Long publishedVersionId,
        String fingerprint,
        List<String> labels,
        Instant updatedAt
) {}

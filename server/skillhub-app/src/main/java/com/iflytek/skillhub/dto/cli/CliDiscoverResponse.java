package com.iflytek.skillhub.dto.cli;

import java.util.List;

public record CliDiscoverResponse(
        List<CliDiscoverItemResponse> items,
        long total,
        int page,
        int size
) {}

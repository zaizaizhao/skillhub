package com.iflytek.skillhub.controller.cli;

import com.iflytek.skillhub.auth.rbac.PlatformPrincipal;
import com.iflytek.skillhub.controller.BaseApiController;
import com.iflytek.skillhub.controller.support.SkillPackageArchiveExtractor;
import com.iflytek.skillhub.domain.namespace.NamespaceRole;
import com.iflytek.skillhub.domain.shared.exception.DomainBadRequestException;
import com.iflytek.skillhub.domain.skill.SkillVisibility;
import com.iflytek.skillhub.domain.skill.validation.PackageEntry;
import com.iflytek.skillhub.dto.ApiResponse;
import com.iflytek.skillhub.dto.ApiResponseFactory;
import com.iflytek.skillhub.dto.cli.CliDeleteResponse;
import com.iflytek.skillhub.dto.cli.CliDiscoverResponse;
import com.iflytek.skillhub.dto.cli.CliDryRunResponse;
import com.iflytek.skillhub.dto.cli.CliPublishResponse;
import com.iflytek.skillhub.dto.cli.CliResolveResponse;
import com.iflytek.skillhub.dto.cli.CliSearchItemResponse;
import com.iflytek.skillhub.dto.cli.CliSearchResponse;
import com.iflytek.skillhub.exception.UnauthorizedException;
import com.iflytek.skillhub.ratelimit.RateLimit;
import com.iflytek.skillhub.service.AuditRequestContext;
import com.iflytek.skillhub.service.cli.CliSkillAppService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.io.InputStreamResource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/cli/v1/skills")
public class CliSkillController extends BaseApiController {
    private static final Pattern NON_NEGATIVE_INTEGER = Pattern.compile("\\d+");
    private static final int DEFAULT_PAGE = 0;
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;

    private final CliSkillAppService cliSkillAppService;
    private final SkillPackageArchiveExtractor archiveExtractor;

    public CliSkillController(CliSkillAppService cliSkillAppService,
                              SkillPackageArchiveExtractor archiveExtractor,
                              ApiResponseFactory responseFactory) {
        super(responseFactory);
        this.cliSkillAppService = cliSkillAppService;
        this.archiveExtractor = archiveExtractor;
    }

    @GetMapping("/search")
    @RateLimit(category = "search", authenticated = 60, anonymous = 20)
    public ApiResponse<CliSearchResponse> search(
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "20") int limit,
            @RequestAttribute(value = "userId", required = false) String userId,
            @RequestAttribute(value = "userNsRoles", required = false) Map<Long, NamespaceRole> userNsRoles) {
        var result = cliSkillAppService.search(q, limit, userId, userNsRoles);
        return ok("response.success.read", new CliSearchResponse(
                result.items().stream()
                        .map(item -> new CliSearchItemResponse(item.namespace(), item.slug(), item.latestVersion(), item.summary()))
                        .toList(),
                result.total(),
                result.limit()
        ));
    }

    @GetMapping("/discover")
    @RateLimit(category = "search", authenticated = 60, anonymous = 20)
    public ApiResponse<CliDiscoverResponse> discover(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String namespace,
            @RequestParam(required = false) String owner,
            @RequestParam(required = false) String ownerId,
            @RequestParam(name = "label", required = false) List<String> labels,
            @RequestParam(required = false) String visibility,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) String page,
            @RequestParam(required = false) String size,
            @RequestAttribute(value = "userId", required = false) String userId,
            @RequestAttribute(value = "userNsRoles", required = false) Map<Long, NamespaceRole> userNsRoles) {
        return ok("response.success.read", cliSkillAppService.discover(
                q,
                namespace,
                resolveOwnerId(owner, ownerId, userId),
                labels,
                resolveVisibility(visibility),
                sort,
                parseNonNegativeInt(page, DEFAULT_PAGE),
                parsePositiveInt(size, DEFAULT_SIZE),
                userId,
                userNsRoles
        ));
    }

    @GetMapping("/{namespace}/{slug}/resolve")
    public ApiResponse<CliResolveResponse> resolve(
            @PathVariable String namespace,
            @PathVariable String slug,
            @RequestParam(required = false) String version,
            @RequestAttribute(value = "userId", required = false) String userId,
            @RequestAttribute(value = "userNsRoles", required = false) Map<Long, NamespaceRole> userNsRoles) {
        return ok("response.success.read", cliSkillAppService.resolve(namespace, slug, version, userId, userNsRoles));
    }

    @GetMapping("/{namespace}/{slug}/download")
    @RateLimit(category = "download", authenticated = 120, anonymous = 30)
    public ResponseEntity<InputStreamResource> downloadLatest(
            @PathVariable String namespace,
            @PathVariable String slug,
            HttpServletRequest request) {
        return cliSkillAppService.downloadLatest(namespace, slug, request);
    }

    @GetMapping("/{namespace}/{slug}/versions/{version}/download")
    @RateLimit(category = "download", authenticated = 120, anonymous = 30)
    public ResponseEntity<InputStreamResource> downloadVersion(
            @PathVariable String namespace,
            @PathVariable String slug,
            @PathVariable String version,
            HttpServletRequest request) {
        return cliSkillAppService.downloadVersion(namespace, slug, version, request);
    }

    @DeleteMapping("/{namespace}/{slug}")
    public ApiResponse<CliDeleteResponse> deleteRemote(
            @PathVariable String namespace,
            @PathVariable String slug,
            @AuthenticationPrincipal PlatformPrincipal principal,
            HttpServletRequest request) {
        return ok("response.success.deleted", cliSkillAppService.deleteRemote(
                namespace, slug, principal.userId(), AuditRequestContext.from(request)));
    }

    @PostMapping(value = "/{namespace}/publish/validate", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RateLimit(category = "publish", authenticated = 10, anonymous = 0)
    public ApiResponse<CliDryRunResponse> validatePublish(
            @PathVariable String namespace,
            @RequestPart("file") MultipartFile file,
            @RequestPart(value = "visibility", required = false) String visibility,
            @AuthenticationPrincipal PlatformPrincipal principal) throws IOException {
        List<PackageEntry> entries;
        try {
            entries = archiveExtractor.extract(file);
        } catch (IllegalArgumentException e) {
            throw new DomainBadRequestException("error.skill.publish.package.invalid", e.getMessage());
        }
        SkillVisibility resolvedVisibility;
        try {
            resolvedVisibility = SkillVisibility.valueOf((visibility != null ? visibility : "PUBLIC").toUpperCase());
        } catch (IllegalArgumentException e) {
            throw new DomainBadRequestException("error.skill.publish.visibility.invalid", visibility);
        }
        var result = cliSkillAppService.validatePublish(
                namespace, entries, principal.userId(), resolvedVisibility, principal.platformRoles());
        return ok("response.success.read", result);
    }

    @PostMapping(value = "/{namespace}/publish", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @RateLimit(category = "publish", authenticated = 10, anonymous = 0)
    public ApiResponse<CliPublishResponse> publish(
            @PathVariable String namespace,
            @RequestPart("file") MultipartFile file,
            @RequestPart(value = "visibility", required = false) String visibility,
            @AuthenticationPrincipal PlatformPrincipal principal) throws IOException {
        List<PackageEntry> entries;
        try {
            entries = archiveExtractor.extract(file);
        } catch (IllegalArgumentException e) {
            throw new DomainBadRequestException("error.skill.publish.package.invalid", e.getMessage());
        }
        var result = cliSkillAppService.publish(
                namespace, entries, principal.userId(),
                SkillVisibility.valueOf((visibility != null ? visibility : "PUBLIC").toUpperCase()),
                principal.platformRoles());
        return ok("response.success.published", result);
    }

    private String resolveOwnerId(String owner, String ownerId, String userId) {
        if (owner != null && !owner.isBlank() && ownerId != null && !ownerId.isBlank()) {
            throw new DomainBadRequestException("error.skill.discover.owner.conflict");
        }
        if (owner == null || owner.isBlank()) {
            return ownerId;
        }
        if (!"self".equalsIgnoreCase(owner.trim())) {
            throw new DomainBadRequestException("error.skill.discover.owner.invalid", owner);
        }
        if (userId == null || userId.isBlank()) {
            throw new UnauthorizedException("error.auth.required");
        }
        return userId;
    }

    private int parseNonNegativeInt(String rawValue, int defaultValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return defaultValue;
        }
        String normalized = rawValue.trim();
        if (!NON_NEGATIVE_INTEGER.matcher(normalized).matches()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(normalized);
        } catch (NumberFormatException ex) {
            return defaultValue;
        }
    }

    private int parsePositiveInt(String rawValue, int defaultValue) {
        int parsed = parseNonNegativeInt(rawValue, defaultValue);
        return parsed > 0 ? Math.min(parsed, MAX_SIZE) : defaultValue;
    }

    private String resolveVisibility(String visibility) {
        if (visibility == null || visibility.isBlank()) {
            return null;
        }
        try {
            return SkillVisibility.valueOf(visibility.trim().toUpperCase(Locale.ROOT)).name();
        } catch (IllegalArgumentException ex) {
            throw new DomainBadRequestException("error.skill.discover.visibility.invalid", visibility);
        }
    }
}

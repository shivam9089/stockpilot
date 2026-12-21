package com.stockpilot.org;

import com.stockpilot.common.web.Nullable;
import com.stockpilot.common.error.ApiException;
import com.stockpilot.common.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.DateTimeException;
import java.time.ZoneId;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/org")
public class OrgController {

    public record OrgResponse(long id, String name, @Nullable String gstin, String timezone) {
        static OrgResponse of(Organization o) {
            return new OrgResponse(o.getId(), o.getName(), o.getGstin(), o.getTimezone());
        }
    }

    public record UpdateOrgRequest(
            @Size(min = 2, max = 120) String name,
            @Pattern(regexp = "^[0-9A-Z]{15}$", message = "must be a 15-character GSTIN") String gstin,
            String timezone) {}

    private final OrganizationRepository orgs;

    public OrgController(OrganizationRepository orgs) {
        this.orgs = orgs;
    }

    @GetMapping
    @Transactional(readOnly = true)
    public OrgResponse get() {
        return OrgResponse.of(load());
    }

    @PatchMapping
    @PreAuthorize("hasRole('OWNER')")
    @Transactional
    public OrgResponse update(@Valid @RequestBody UpdateOrgRequest req) {
        Organization org = load();
        if (req.name() != null) org.setName(req.name().trim());
        if (req.gstin() != null) org.setGstin(req.gstin());
        if (req.timezone() != null) {
            try {
                org.setTimezone(ZoneId.of(req.timezone()).getId());
            } catch (DateTimeException e) {
                throw ApiException.badRequest("VALIDATION_FAILED", "Unknown timezone");
            }
        }
        return OrgResponse.of(org);
    }

    private Organization load() {
        return orgs.findById(CurrentUser.get().orgId()).orElseThrow(() -> ApiException.notFound("Organization"));
    }
}

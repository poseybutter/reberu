package reberu.core.calendar.controller;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reberu.core.access.Access;
import reberu.core.access.AccessLevel;
import reberu.core.access.OrgContext;
import reberu.core.calendar.dto.HolidayRequests;
import reberu.core.calendar.service.HolidayService;
import reberu.core.calendar.service.HolidayService.HolidayView;
import reberu.core.support.IdempotentRequest;
import reberu.core.support.IdempotentRequests;

@RestController
@RequestMapping("/api/orgs/{orgId}/holidays")
class HolidayController {

    private final HolidayService holidays;
    private final IdempotentRequests idempotentRequests;

    HolidayController(HolidayService holidays, IdempotentRequests idempotentRequests) {
        this.holidays = holidays;
        this.idempotentRequests = idempotentRequests;
    }

    @GetMapping
    @Access(AccessLevel.ORG_ADMIN)
    List<HolidayView> list(OrgContext org, @RequestParam(required = false) Integer year) {
        return holidays.list(org.orgId(), year);
    }

    @PostMapping
    @Access(value = AccessLevel.ORG_ADMIN, write = true)
    ResponseEntity<String> add(OrgContext org,
            @RequestHeader(name = IdempotentRequest.HEADER, required = false) String key,
            @Valid @RequestBody HolidayRequests.Create body, HttpServletRequest request) {
        IdempotentRequest idempotent = IdempotentRequest.of(org.accountId(), key, request, body);
        return idempotentRequests.execute(idempotent, () -> ResponseEntity.status(HttpStatus.CREATED)
                .body(new HolidayRequests.Created(holidays.add(org.orgId(), org.accountId(), body.day(),
                        body.name()))));
    }

    @PatchMapping("/{holidayId}")
    @Access(value = AccessLevel.ORG_ADMIN, write = true)
    HolidayView rename(OrgContext org, @PathVariable UUID holidayId,
            @Valid @RequestBody HolidayRequests.Rename body) {
        return holidays.rename(org.orgId(), holidayId, org.accountId(), body.version(), body.name());
    }

    @DeleteMapping("/{holidayId}")
    @Access(value = AccessLevel.ORG_ADMIN, write = true)
    ResponseEntity<Void> remove(OrgContext org, @PathVariable UUID holidayId) {
        holidays.remove(org.orgId(), holidayId, org.accountId());
        return ResponseEntity.noContent().build();
    }

}

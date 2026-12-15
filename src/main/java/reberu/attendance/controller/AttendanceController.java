package reberu.attendance.controller;

import java.time.Clock;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.format.annotation.DateTimeFormat.ISO;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reberu.attendance.service.AttendanceService;
import reberu.attendance.service.AttendanceService.Board;
import reberu.attendance.service.AttendanceVisits;
import reberu.core.access.Access;
import reberu.core.access.AccessLevel;
import reberu.core.access.TeamContext;

@RestController
@RequestMapping("/api/teams/{teamId}/attendance")
class AttendanceController {

    private final AttendanceService attendance;
    private final AttendanceVisits visits;
    private final Clock clock = Clock.systemUTC();

    AttendanceController(AttendanceService attendance, AttendanceVisits visits) {
        this.attendance = attendance;
        this.visits = visits;
    }

    @GetMapping
    @Access(AccessLevel.TEAM_MEMBERSHIP)
    Board board(TeamContext team, @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = ISO.DATE) LocalDate to) {
        visits.visited(team, clock.instant());
        return attendance.board(team, from, to);
    }

}

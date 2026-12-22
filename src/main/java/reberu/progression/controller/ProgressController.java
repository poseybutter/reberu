package reberu.progression.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reberu.core.access.Access;
import reberu.core.access.AccessLevel;
import reberu.core.access.TeamContext;
import reberu.progression.service.ProgressView;
import reberu.progression.service.ProgressView.Progress;

@RestController
@RequestMapping("/api/teams/{teamId}/progress")
class ProgressController {

    private final ProgressView progressView;

    ProgressController(ProgressView progressView) {
        this.progressView = progressView;
    }

    @GetMapping
    @Access(AccessLevel.TEAM_MEMBERSHIP)
    Progress progress(TeamContext team) {
        return progressView.progress(team);
    }

}

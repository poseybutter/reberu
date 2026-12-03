package reberu.project.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import reberu.core.support.Owned;
import reberu.core.support.Owned.Ownership;

@Entity
@Owned(Ownership.TEAM)
@Table(name = "project_member")
public class ProjectMember {

    @Id
    private UUID id;

    @Column(name = "team_id", nullable = false, updatable = false)
    private UUID teamId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ProjectMember() {
    }

    public static ProjectMember create(UUID id, UUID teamId, UUID projectId, UUID accountId, Instant at) {
        ProjectMember member = new ProjectMember();
        member.id = id;
        member.teamId = teamId;
        member.projectId = projectId;
        member.accountId = accountId;
        member.createdAt = at;
        return member;
    }

    public UUID accountId() {
        return accountId;
    }

}

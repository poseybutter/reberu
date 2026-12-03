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
@Table(name = "project_field_value")
public class ProjectFieldValue {

    public static final int CONTENT_MAX = 2000;

    @Id
    private UUID id;

    @Column(name = "team_id", nullable = false, updatable = false)
    private UUID teamId;

    @Column(name = "project_id", nullable = false, updatable = false)
    private UUID projectId;

    @Column(name = "field_id", nullable = false, updatable = false)
    private UUID fieldId;

    @Column(nullable = false)
    private String content;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected ProjectFieldValue() {
    }

    public static ProjectFieldValue create(UUID id, UUID teamId, UUID projectId, UUID fieldId, String content,
            Instant at) {
        ProjectFieldValue value = new ProjectFieldValue();
        value.id = id;
        value.teamId = teamId;
        value.projectId = projectId;
        value.fieldId = fieldId;
        value.content = content;
        value.createdAt = at;
        value.updatedAt = at;
        return value;
    }

    public void change(String content, Instant at) {
        this.content = content;
        this.updatedAt = at;
    }

    public UUID fieldId() {
        return fieldId;
    }

    public String content() {
        return content;
    }

}

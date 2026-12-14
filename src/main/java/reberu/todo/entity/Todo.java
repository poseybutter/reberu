package reberu.todo.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import reberu.core.support.Owned;
import reberu.core.support.Owned.Ownership;

@Entity
@Owned(Ownership.TEAM)
@Table(name = "todo")
public class Todo {

    public static final int CONTENT_MAX = 200;

    @Id
    private UUID id;

    @Column(name = "team_id", nullable = false, updatable = false)
    private UUID teamId;

    @Column(name = "account_id", nullable = false, updatable = false)
    private UUID accountId;

    @Column(nullable = false)
    private LocalDate day;

    @Column(nullable = false)
    private String content;

    @Column(nullable = false)
    private boolean done;

    @Column(name = "done_on")
    private LocalDate doneOn;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @Version
    @Column(nullable = false)
    private int version;

    protected Todo() {
    }

    public static Todo create(UUID id, UUID teamId, UUID accountId, LocalDate day, String content, int sortOrder,
            Instant at) {
        Todo todo = new Todo();
        todo.id = id;
        todo.teamId = teamId;
        todo.accountId = accountId;
        todo.day = day;
        todo.content = content;
        todo.sortOrder = sortOrder;
        todo.createdAt = at;
        todo.updatedAt = at;
        return todo;
    }

    public boolean rename(String next, Instant at) {
        if (content.equals(next)) {
            return false;
        }
        this.content = next;
        this.updatedAt = at;
        return true;
    }

    public void check(LocalDate today, Instant at) {
        this.done = true;
        this.doneOn = today;
        this.updatedAt = at;
    }

    public void uncheck(Instant at) {
        this.done = false;
        this.doneOn = null;
        this.updatedAt = at;
    }

    public void moveTo(LocalDate next, int order, Instant at) {
        this.day = next;
        this.sortOrder = order;
        this.updatedAt = at;
    }

    public void reorder(int order, Instant at) {
        if (sortOrder != order) {
            this.sortOrder = order;
            this.updatedAt = at;
        }
    }

    public void delete(Instant at) {
        this.deletedAt = at;
        this.updatedAt = at;
    }

    public UUID id() {
        return id;
    }

    public UUID teamId() {
        return teamId;
    }

    public UUID accountId() {
        return accountId;
    }

    public LocalDate day() {
        return day;
    }

    public String content() {
        return content;
    }

    public boolean done() {
        return done;
    }

    public LocalDate doneOn() {
        return doneOn;
    }

    public int sortOrder() {
        return sortOrder;
    }

    public int version() {
        return version;
    }

}

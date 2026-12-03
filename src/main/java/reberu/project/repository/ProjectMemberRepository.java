package reberu.project.repository;

import java.util.List;
import java.util.UUID;
import org.springframework.data.repository.Repository;
import reberu.project.entity.ProjectMember;

public interface ProjectMemberRepository extends Repository<ProjectMember, UUID> {

    <S extends ProjectMember> List<S> saveAll(Iterable<S> members);

    void deleteAll(Iterable<? extends ProjectMember> members);

    void flush();

    List<ProjectMember> findByTeamIdAndProjectId(UUID teamId, UUID projectId);

}

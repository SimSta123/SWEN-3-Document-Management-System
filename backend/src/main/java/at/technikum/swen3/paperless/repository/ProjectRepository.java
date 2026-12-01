package at.technikum.swen3.paperless.repository;

import at.technikum.swen3.paperless.model.ProjectEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.List;

public interface ProjectRepository extends JpaRepository<ProjectEntity, Long> {
    List<ProjectEntity> findByOwnerIdOrderByIdAsc(long ownerId);
    Optional<ProjectEntity> findByIdAndOwnerId(long id, long ownerId);

    // Serialize tree edits for one account before reading its hierarchy.
    @Query(value = "select id from accounts where id = :ownerId for update", nativeQuery = true)
    long lockHierarchy(long ownerId);

    List<ProjectEntity> findByOwnerIdAndParentId(long ownerId, long parentId);

    boolean existsByIdAndOwnerId(long id, long ownerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ProjectEntity p where p.id = :projectId and p.ownerId = :ownerId")
    Optional<ProjectEntity> findOwnedForUpdate(long projectId, long ownerId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from ProjectEntity p where p.id = :projectId")
    Optional<ProjectEntity> findForUpdate(@Param("projectId") long projectId);
}

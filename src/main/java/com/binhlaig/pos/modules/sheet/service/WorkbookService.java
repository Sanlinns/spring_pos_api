package com.binhlaig.pos.modules.sheet.service;

import com.binhlaig.pos.modules.sheet.entity.Workbook;
import com.binhlaig.pos.modules.sheet.repository.WorkbookRepository;
import com.binhlaig.pos.modules.sheet.dto.*;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.data.domain.*;

import java.time.Instant;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

@Service
@Transactional
public class WorkbookService {
    private final WorkbookRepository repo;
    private final long maxBytes;

    public WorkbookService(WorkbookRepository repo,
                           @Value("${sheet.max-payload-bytes:10485760}") long maxBytes) {
        this.repo = repo;
        this.maxBytes = maxBytes;
    }

    private void validate(JsonNode data) {
        WorkbookValidation.validate(data, Math.min(maxBytes,5L*1024*1024));
    }

    private Workbook owned(String owner, UUID id, boolean trash) {
        return repo.findByIdAndOwnerId(id, owner)
                .filter(w -> (w.getDeletedAt() != null) == trash)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workbook not found"));
    }

    public WorkbookResponse create(String owner, CreateWorkbookRequest request) {
        validate(request.data());
        Workbook workbook = new Workbook();
        workbook.setOwnerId(owner);
        workbook.setName(request.name().trim());
        workbook.setData(request.data().deepCopy());
        return response(repo.saveAndFlush(workbook));
    }

    @Transactional(readOnly = true)
    public Page<WorkbookSummaryResponse> list(String owner, boolean trash, boolean starred,
                                              String search, int page, int size,
                                              String sort, String direction) {
        if (page < 0 || size < 1 || size > 100
                || !(sort.equals("updatedAt") || sort.equals("lastOpenedAt"))
                || !(direction.equals("asc") || direction.equals("desc"))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination or sorting");
        }
        // Treat SQL LIKE wildcards in user searches as literal characters.
        String escaped = search.replace("!", "!!").replace("%", "!%").replace("_", "!_");
        Sort ordering = Sort.by(Sort.Direction.fromString(direction), sort).and(Sort.by("id"));
        return repo.list(owner, trash, starred, sort.equals("lastOpenedAt"), escaped,
                PageRequest.of(page, size, ordering));
    }

    public WorkbookResponse open(String owner, UUID id) {
        Workbook workbook = owned(owner, id, false);
        workbook.setLastOpenedAt(Instant.now());
        return response(repo.saveAndFlush(workbook));
    }

    public WorkbookResponse save(String owner, UUID id, UpdateWorkbookRequest request) {
        Workbook workbook = owned(owner, id, false);
        if (!workbook.getRevision().equals(request.revision())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Workbook changed; reopen before saving");
        }
        validate(request.data());
        workbook.setData(request.data().deepCopy());
        // Also dirty identical saves so every successful save returns a new revision.
        workbook.setUpdatedAt(Instant.now());
        return response(repo.saveAndFlush(workbook));
    }

    public WorkbookResponse rename(String owner, UUID id, RenameWorkbookRequest request) {
        Workbook workbook = owned(owner, id, false);
        expectRevision(workbook, request.revision());
        workbook.setName(request.name().trim());
        workbook.setUpdatedAt(Instant.now());
        return response(repo.saveAndFlush(workbook));
    }

    public WorkbookResponse star(String owner, UUID id, StarWorkbookRequest request) {
        Workbook workbook = owned(owner, id, false);
        expectRevision(workbook, request.revision());
        workbook.setStarred(request.starred());
        workbook.setUpdatedAt(Instant.now());
        return response(repo.saveAndFlush(workbook));
    }

    public WorkbookResponse duplicate(String owner, UUID id) {
        Workbook workbook = owned(owner, id, false);
        String name = workbook.getName();
        return create(owner, new CreateWorkbookRequest(
                name.substring(0, Math.min(name.length(), 248)) + " (copy)", workbook.getData()));
    }

    private Workbook lockOwned(String owner, UUID id, boolean trash) {
        return repo.lockOwned(id, owner)
                .filter(w -> (w.getDeletedAt() != null) == trash)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Workbook not found"));
    }

    public void trash(String owner, UUID id) {
        // Serialize lifecycle operations with guest saves before the trigger locks shares.
        Workbook workbook = lockOwned(owner, id, false);
        workbook.setDeletedAt(Instant.now());
        repo.saveAndFlush(workbook);
    }

    public WorkbookResponse restore(String owner, UUID id) {
        Workbook workbook = lockOwned(owner, id, true);
        workbook.setDeletedAt(null);
        return response(repo.saveAndFlush(workbook));
    }

    public void permanent(String owner, UUID id) {
        repo.delete(lockOwned(owner, id, true));
        repo.flush();
    }

    public static WorkbookResponse response(Workbook workbook) {
        return new WorkbookResponse(workbook.getId(), workbook.getName(), workbook.getData(),
                workbook.isStarred(), workbook.getRevision(), workbook.getCreatedAt(),
                workbook.getUpdatedAt(), workbook.getLastOpenedAt(), workbook.getDeletedAt());
    }

    private void expectRevision(Workbook workbook, Long revision) {
        if (!workbook.getRevision().equals(revision)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Workbook changed; reopen before saving");
        }
    }
}

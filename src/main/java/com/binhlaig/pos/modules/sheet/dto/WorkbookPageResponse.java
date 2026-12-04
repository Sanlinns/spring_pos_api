package com.binhlaig.pos.modules.sheet.dto;

import org.springframework.data.domain.Page;
import java.util.List;

public record WorkbookPageResponse(List<WorkbookSummaryResponse> content, long totalElements,
        int totalPages, int number, int size, boolean first, boolean last) {
    public static WorkbookPageResponse from(Page<WorkbookSummaryResponse> page) {
        return new WorkbookPageResponse(page.getContent(), page.getTotalElements(), page.getTotalPages(),
                page.getNumber(), page.getSize(), page.isFirst(), page.isLast());
    }
}

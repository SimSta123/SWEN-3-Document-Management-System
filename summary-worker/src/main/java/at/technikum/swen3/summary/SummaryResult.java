package at.technikum.swen3.summary;

import java.util.UUID;

public record SummaryResult(long documentId, String summary, boolean failed, UUID requestId) {}

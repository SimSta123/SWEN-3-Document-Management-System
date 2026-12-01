package at.technikum.swen3.summary;

import java.util.UUID;

public record OcrResult(long documentId, String text, UUID requestId) {}
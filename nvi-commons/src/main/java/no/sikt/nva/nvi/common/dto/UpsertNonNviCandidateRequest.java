package no.sikt.nva.nvi.common.dto;

import java.net.URI;
import java.time.Instant;

public record UpsertNonNviCandidateRequest(URI publicationId, Instant modifiedDate)
    implements CandidateType {}

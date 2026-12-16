package no.sikt.nva.nvi.common.service.model;

import static java.util.Collections.emptyList;
import static java.util.UUID.randomUUID;
import static no.sikt.nva.nvi.common.UpsertRequestBuilder.randomUpsertRequestBuilder;
import static no.sikt.nva.nvi.common.db.DbCandidateFixtures.getExpectedCandidateDao;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class CandidateFromDaoTest {

  @Test
  void shouldUsePublicationModifiedDateWhenEvaluatedPublicationModifiedDateIsMissing() {
    var request = randomUpsertRequestBuilder().build();
    var candidateDao = getExpectedCandidateDao(randomUUID(), Instant.now(), request);
    var dbCandidateWithoutEvaluatedDate =
        candidateDao.candidate().copy().evaluatedPublicationModifiedDate(null).build();
    var existingCandidateDao =
        candidateDao.copy().candidate(dbCandidateWithoutEvaluatedDate).build();

    var candidate = Candidate.fromDao(existingCandidateDao, emptyList(), emptyList(), null);

    assertThat(candidate.evaluatedPublicationModifiedDate())
        .isEqualTo(request.publicationDetails().modifiedDate());
  }
}

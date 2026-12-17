package no.sikt.nva.nvi.common.service;

import static no.sikt.nva.nvi.common.UpsertRequestBuilder.fromRequest;
import static no.sikt.nva.nvi.common.UpsertRequestBuilder.randomUpsertRequestBuilder;
import static no.sikt.nva.nvi.common.model.CandidateFixtures.setupRandomApplicableCandidate;
import static org.assertj.core.api.Assertions.assertThat;

import no.sikt.nva.nvi.common.dto.PublicationDetailsDtoBuilder;
import no.sikt.nva.nvi.common.dto.UpsertNonNviCandidateRequest;
import org.junit.jupiter.api.Test;

class StaleEvaluationRequestTest extends CandidateTestSetup {

  private static final int SECONDS_BETWEEN_VERSIONS = 60;

  @Test
  void shouldKeepCandidateWhenUpsertRequestIsOlderThanEvaluatedVersion() {
    var request = randomUpsertRequestBuilder().build();
    var candidate = scenario.upsertCandidate(request);
    var olderModifiedDate =
        request.publicationDetails().modifiedDate().minusSeconds(SECONDS_BETWEEN_VERSIONS);
    var olderDetails =
        new PublicationDetailsDtoBuilder(request.publicationDetails())
            .withModifiedDate(olderModifiedDate)
            .build();
    var olderRequest = fromRequest(request).withPublicationDetails(olderDetails).build();

    candidateService.upsertCandidate(olderRequest);

    var persistedCandidate = candidateService.getCandidateByIdentifier(candidate.identifier());
    assertThat(persistedCandidate.revision()).isEqualTo(candidate.revision());
  }

  @Test
  void shouldUpdateCandidateWhenUpsertRequestIsFromSameVersionAsEvaluatedVersion() {
    var request = randomUpsertRequestBuilder().build();
    var candidate = scenario.upsertCandidate(request);
    var requestFromSameVersion = fromRequest(request).build();

    candidateService.upsertCandidate(requestFromSameVersion);

    var persistedCandidate = candidateService.getCandidateByIdentifier(candidate.identifier());
    assertThat(persistedCandidate.revision()).isGreaterThan(candidate.revision());
  }

  @Test
  void shouldUpdateCandidateWhenUpsertRequestHasNoModifiedDate() {
    var request = randomUpsertRequestBuilder().build();
    var candidate = scenario.upsertCandidate(request);
    var detailsWithoutModifiedDate =
        new PublicationDetailsDtoBuilder(request.publicationDetails())
            .withModifiedDate(null)
            .build();
    var requestWithoutModifiedDate =
        fromRequest(request).withPublicationDetails(detailsWithoutModifiedDate).build();

    candidateService.upsertCandidate(requestWithoutModifiedDate);

    var persistedCandidate = candidateService.getCandidateByIdentifier(candidate.identifier());
    assertThat(persistedCandidate.revision()).isGreaterThan(candidate.revision());
  }

  @Test
  void shouldUpdateCandidateWhenEvaluatedVersionHasNoModifiedDate() {
    var request = randomUpsertRequestBuilder().build();
    var detailsWithoutModifiedDate =
        new PublicationDetailsDtoBuilder(request.publicationDetails())
            .withModifiedDate(null)
            .build();
    var candidate =
        scenario.upsertCandidate(
            fromRequest(request).withPublicationDetails(detailsWithoutModifiedDate).build());
    assertThat(candidate.publicationDetails().modifiedDate()).isNull();

    candidateService.upsertCandidate(request);

    var persistedCandidate = candidateService.getCandidateByIdentifier(candidate.identifier());
    assertThat(persistedCandidate.revision()).isGreaterThan(candidate.revision());
  }

  @Test
  void shouldUpdateToNonCandidateAndKeepEvaluatedDateWhenRequestHasNoModifiedDate() {
    var candidate = setupRandomApplicableCandidate(scenario);
    var requestWithoutModifiedDate =
        new UpsertNonNviCandidateRequest(candidate.getPublicationId(), null);

    candidateService.updateCandidate(requestWithoutModifiedDate);

    var persistedCandidate = candidateService.getCandidateByIdentifier(candidate.identifier());
    assertThat(persistedCandidate.isApplicable()).isFalse();
    assertThat(persistedCandidate.publicationDetails().modifiedDate())
        .isEqualTo(candidate.publicationDetails().modifiedDate());
  }

  @Test
  void shouldKeepNonCandidateWhenUpsertRequestIsOlderThanNonCandidateRequest() {
    var olderRequest = randomUpsertRequestBuilder().build();
    var candidate = scenario.upsertCandidate(olderRequest);
    var newerModifiedDate =
        olderRequest.publicationDetails().modifiedDate().plusSeconds(SECONDS_BETWEEN_VERSIONS);
    candidateService.updateCandidate(
        new UpsertNonNviCandidateRequest(candidate.getPublicationId(), newerModifiedDate));
    var nonCandidate = candidateService.getCandidateByIdentifier(candidate.identifier());

    candidateService.upsertCandidate(olderRequest);

    var persistedCandidate = candidateService.getCandidateByIdentifier(candidate.identifier());
    assertThat(persistedCandidate.isApplicable()).isFalse();
    assertThat(persistedCandidate.revision()).isEqualTo(nonCandidate.revision());
  }

  @Test
  void shouldKeepCandidateWhenNonCandidateRequestIsOlderThanEvaluatedVersion() {
    var candidate = setupRandomApplicableCandidate(scenario);
    var olderModifiedDate =
        candidate.publicationDetails().modifiedDate().minusSeconds(SECONDS_BETWEEN_VERSIONS);
    var olderRequest =
        new UpsertNonNviCandidateRequest(candidate.getPublicationId(), olderModifiedDate);

    candidateService.updateCandidate(olderRequest);

    var persistedCandidate = candidateService.getCandidateByIdentifier(candidate.identifier());
    assertThat(persistedCandidate.isApplicable()).isTrue();
    assertThat(persistedCandidate.revision()).isEqualTo(candidate.revision());
  }
}

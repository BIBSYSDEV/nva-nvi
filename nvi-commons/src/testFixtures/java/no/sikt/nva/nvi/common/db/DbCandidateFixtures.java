package no.sikt.nva.nvi.common.db;

import static java.util.UUID.randomUUID;
import static no.sikt.nva.nvi.common.db.DbPointCalculationFixtures.getExpectedPointCalculation;
import static no.sikt.nva.nvi.common.db.DbPointCalculationFixtures.randomPointCalculationBuilder;
import static no.sikt.nva.nvi.common.db.DbPublicationDetailsFixtures.getExpectedPublicationDetails;
import static no.sikt.nva.nvi.common.db.DbPublicationDetailsFixtures.randomPublicationBuilder;
import static no.sikt.nva.nvi.common.model.NviCreatorFixtures.mapToDbCreators;
import static no.sikt.nva.nvi.test.TestUtils.randomName;
import static no.sikt.nva.nvi.test.TestUtils.randomOrcid;
import static no.sikt.nva.nvi.test.TestUtils.randomYear;
import static no.unit.nva.testutils.RandomDataGenerator.randomUri;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import no.sikt.nva.nvi.common.db.CandidateDao.DbCandidate;
import no.sikt.nva.nvi.common.db.model.DbPointCalculation;
import no.sikt.nva.nvi.common.db.model.DbPublicationDate;
import no.sikt.nva.nvi.common.db.model.DbPublicationDetails;
import no.sikt.nva.nvi.common.dto.UpsertNviCandidateRequest;
import no.sikt.nva.nvi.common.service.model.Candidate;

public final class DbCandidateFixtures {

  private DbCandidateFixtures() {}

  public static DbCandidate randomCandidate() {
    return randomCandidateBuilder(true).build();
  }

  public static DbCandidate.Builder randomCandidateBuilder(boolean applicable) {
    return randomCandidateBuilder(applicable, randomUri());
  }

  public static DbCandidate.Builder randomCandidateBuilder(boolean applicable, URI organizationId) {
    var publicationDetails = randomPublicationBuilder(organizationId).build();
    return randomCandidateBuilder(organizationId, publicationDetails).applicable(applicable);
  }

  public static DbCandidate randomCandidateWithYear(URI organizationId, String year) {
    var publicationDate = new DbPublicationDate(year, null, null);
    var publicationDetails =
        randomPublicationBuilder(organizationId).publicationDate(publicationDate).build();
    return randomCandidateBuilder(organizationId, publicationDetails).applicable(true).build();
  }

  public static DbCandidate.Builder randomCandidateBuilder(
      URI organizationId, DbPublicationDetails publicationDetails) {
    var creatorId = randomUri();
    var pointCalculation = randomPointCalculationBuilder(creatorId, organizationId).build();
    return randomCandidateBuilder(organizationId, publicationDetails, pointCalculation);
  }

  public static DbCandidate.Builder randomCandidateBuilder(
      URI organizationId,
      DbPublicationDetails publicationDetails,
      DbPointCalculation pointCalculation) {
    return DbCandidate.builder()
        .pointCalculation(pointCalculation)
        .publicationDetails(publicationDetails)
        .applicable(true)
        .createdDate(Instant.now())
        .modifiedDate(Instant.now())
        .creators(
            List.of(randomDbUnverifiedCreator(organizationId), randomDbCreator(organizationId)));
  }

  private static CandidateDao.DbUnverifiedCreator randomDbUnverifiedCreator(URI organizationId) {
    return CandidateDao.DbUnverifiedCreator.builder()
        .creatorName(randomName())
        .affiliations(List.of(organizationId))
        .build();
  }

  private static CandidateDao.DbCreator randomDbCreator(URI organizationId) {
    return CandidateDao.DbCreator.builder()
        .creatorId(randomUri())
        .orcid(randomOrcid())
        .affiliations(List.of(organizationId))
        .build();
  }

  public static DbCandidate getExpectedUpdatedDbCandidate(
      Candidate candidate, UpsertNviCandidateRequest request) {
    return getExpectedDbCandidate(candidate.identifier(), candidate.createdDate(), request);
  }

  public static DbCandidate getExpectedDbCandidate(
      UUID candidateIdentifier, Instant createdDate, UpsertNviCandidateRequest request) {
    return getExpectedCandidateDao(candidateIdentifier, createdDate, request).candidate();
  }

  public static CandidateDao getExpectedCandidateDao(
      UUID candidateIdentifier, Instant createdDate, UpsertNviCandidateRequest request) {
    var dtoPublicationDetails = request.publicationDetails();
    var dbCreators = mapToDbCreators(request.nviCreators());
    var dbPointCalculation = getExpectedPointCalculation(request);
    var dbPublicationDetails = getExpectedPublicationDetails(request);
    var dbCandidate =
        DbCandidate.builder()
            .pointCalculation(dbPointCalculation)
            .publicationDetails(dbPublicationDetails)
            .applicable(dtoPublicationDetails.isApplicable())
            .creators(dbCreators)
            .createdDate(createdDate)
            .evaluatedPublicationModifiedDate(dtoPublicationDetails.modifiedDate())
            .build();
    return CandidateDao.builder()
        .identifier(candidateIdentifier)
        .candidate(dbCandidate)
        .version(randomUUID().toString())
        .periodYear(randomYear())
        .build();
  }
}

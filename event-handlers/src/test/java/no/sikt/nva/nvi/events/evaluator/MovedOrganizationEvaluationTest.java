package no.sikt.nva.nvi.events.evaluator;

import static no.sikt.nva.nvi.common.db.PeriodRepositoryFixtures.setupOpenPeriod;
import static no.sikt.nva.nvi.common.dto.CustomerDtoFixtures.getDefaultCustomers;
import static no.sikt.nva.nvi.common.model.PublicationDateFixtures.randomPublicationDate;
import static no.sikt.nva.nvi.test.TestConstants.COUNTRY_CODE_NORWAY;
import static no.sikt.nva.nvi.test.TestUtils.randomContributorId;
import static no.unit.nva.testutils.RandomDataGenerator.randomString;
import static no.unit.nva.testutils.RandomDataGenerator.randomUri;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.stream.Stream;
import no.sikt.nva.nvi.common.SampleExpandedPublicationFactory;
import no.sikt.nva.nvi.common.client.model.Organization;
import no.sikt.nva.nvi.common.service.model.ApprovalStatus;
import no.sikt.nva.nvi.common.service.model.Candidate;
import no.sikt.nva.nvi.test.SampleExpandedContributor;
import nva.commons.core.paths.UriWrapper;
import nva.commons.logutils.LogRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MovedOrganizationEvaluationTest extends EvaluationTest {
  private SampleExpandedPublicationFactory factory;
  private Organization existingInstitution;
  private Organization addedInstitution;
  private Organization firstUnresolvedUnit;
  private Organization secondUnresolvedUnit;
  private SampleExpandedContributor existingCreator;

  @BeforeEach
  void setup() {
    var publicationDate = randomPublicationDate();
    setupOpenPeriod(scenario, publicationDate.year());
    factory =
        new SampleExpandedPublicationFactory(getDefaultCustomers())
            .withPublicationDate(publicationDate);
    existingInstitution = factory.setupTopLevelOrganization(COUNTRY_CODE_NORWAY, true);
    addedInstitution = factory.setupTopLevelOrganization(COUNTRY_CODE_NORWAY, true);
    firstUnresolvedUnit = factory.setupTopLevelOrganization(COUNTRY_CODE_NORWAY, false);
    secondUnresolvedUnit = factory.setupTopLevelOrganization(COUNTRY_CODE_NORWAY, false);
    mockGetAllCustomersResponse(factory.getCustomerOrganizations());
    existingCreator = creatorAffiliatedWith(randomContributorId(), existingInstitution);
  }

  @Test
  void shouldKeepApprovalWhenTwoCreatorsAreResolvedToSameNewInstitution() {
    var firstCreatorId = randomContributorId();
    var secondCreatorId = randomContributorId();
    var candidate =
        evaluateAndApproveExistingInstitution(
            existingCreator,
            creatorAffiliatedWith(firstCreatorId, firstUnresolvedUnit),
            creatorAffiliatedWith(secondCreatorId, secondUnresolvedUnit));

    var updatedCandidate =
        evaluate(
            existingCreator,
            creatorAffiliatedWith(firstCreatorId, addedInstitution.hasPart().get(0)),
            creatorAffiliatedWith(secondCreatorId, addedInstitution.hasPart().get(1)));

    assertThat(updatedCandidate.pointCalculation().creatorShareCount()).isEqualTo(3);
    assertThatPointsForExistingInstitutionAreUnchanged(candidate, updatedCandidate);
    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.APPROVED);
  }

  @Test
  void shouldKeepApprovalWhenExistingCreatorIsResolvedToNewInstitution() {
    var creatorId = randomContributorId();
    var candidate =
        evaluateAndApproveExistingInstitution(
            creatorAffiliatedWith(creatorId, existingInstitution, firstUnresolvedUnit));

    var updatedCandidate =
        evaluate(
            creatorAffiliatedWith(
                creatorId, existingInstitution, addedInstitution.hasPart().getFirst()));

    assertThat(updatedCandidate.pointCalculation().creatorShareCount()).isEqualTo(2);
    assertThatPointsForExistingInstitutionAreUnchanged(candidate, updatedCandidate);
    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.APPROVED);
  }

  @Test
  void shouldResetApprovalWhenTwoUnitsOfOneCreatorAreResolvedToSameNewInstitution() {
    var creatorId = randomContributorId();
    var candidate =
        evaluateAndApproveExistingInstitution(
            existingCreator,
            creatorAffiliatedWith(creatorId, firstUnresolvedUnit, secondUnresolvedUnit));

    var updatedCandidate =
        evaluate(
            existingCreator,
            creatorAffiliatedWith(
                creatorId, addedInstitution.hasPart().get(0), addedInstitution.hasPart().get(1)));

    assertThat(candidate.pointCalculation().creatorShareCount()).isEqualTo(3);
    assertThat(updatedCandidate.pointCalculation().creatorShareCount()).isEqualTo(2);
    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.PENDING);
  }

  @Test
  void shouldResetApprovalWhenNewCreatorFromNewInstitutionIsAdded() {
    var candidate = evaluateAndApproveExistingInstitution(existingCreator);

    var updatedCandidate =
        evaluate(existingCreator, creatorAffiliatedWith(randomContributorId(), addedInstitution));

    assertThat(candidate.pointCalculation().creatorShareCount()).isEqualTo(1);
    assertThat(updatedCandidate.pointCalculation().creatorShareCount()).isEqualTo(2);
    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.PENDING);
  }

  @Test
  void shouldKeepRejectionWhenExistingInstitutionHasUnverifiedCreator() {
    var unverifiedCreator = unverifiedCreatorAffiliatedWith(existingInstitution);
    var creatorId = randomContributorId();
    var candidate =
        evaluate(unverifiedCreator, creatorAffiliatedWith(creatorId, firstUnresolvedUnit));
    scenario.updateApprovalStatus(
        candidate.identifier(), ApprovalStatus.REJECTED, existingInstitution.id());

    var updatedCandidate =
        evaluate(
            unverifiedCreator,
            creatorAffiliatedWith(creatorId, addedInstitution.hasPart().getFirst()));

    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.REJECTED);
  }

  @Test
  void shouldResetApprovalWhenOneOfTwoUnverifiedCreatorsWithSameNameIsRemoved() {
    var name = randomString();
    var unverifiedCreator = unverifiedCreatorWithName(name, existingInstitution);
    var creatorAtAddedInstitution = creatorAffiliatedWith(randomContributorId(), addedInstitution);
    var candidate =
        evaluate(
            unverifiedCreator,
            unverifiedCreatorWithName(name, existingInstitution),
            creatorAtAddedInstitution);
    scenario.updateApprovalStatus(
        candidate.identifier(), ApprovalStatus.REJECTED, existingInstitution.id());

    var updatedCandidate = evaluate(unverifiedCreator, creatorAtAddedInstitution);

    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.PENDING);
  }

  @Test
  void shouldKeepRejectionWhenUnverifiedCreatorChangesUnitWithinSameInstitution() {
    var name = randomString();
    var firstUnit = existingInstitution.hasPart().get(0);
    var secondUnit = existingInstitution.hasPart().get(1);
    var creatorAtAddedInstitution = creatorAffiliatedWith(randomContributorId(), addedInstitution);
    var candidate = evaluate(unverifiedCreatorWithName(name, firstUnit), creatorAtAddedInstitution);
    scenario.updateApprovalStatus(
        candidate.identifier(), ApprovalStatus.REJECTED, existingInstitution.id());

    var updatedCandidate =
        evaluate(unverifiedCreatorWithName(name, secondUnit), creatorAtAddedInstitution);

    assertThat(updatedCandidate.getNviCreatorAffiliations())
        .contains(secondUnit.id())
        .doesNotContain(firstUnit.id());
    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.REJECTED);
  }

  @Test
  void shouldOnlyResetInstitutionThatGetsCreatorResolvedFromMovedUnit() {
    var creatorAtAddedInstitution = creatorAffiliatedWith(randomContributorId(), addedInstitution);
    var movedCreatorId = randomContributorId();
    var candidate =
        evaluateAndApproveBothInstitutions(
            existingCreator,
            creatorAtAddedInstitution,
            creatorAffiliatedWith(movedCreatorId, firstUnresolvedUnit));

    var updatedCandidate =
        evaluate(
            existingCreator,
            creatorAtAddedInstitution,
            creatorAffiliatedWith(movedCreatorId, addedInstitution.hasPart().getFirst()));

    assertThatPointsForExistingInstitutionAreUnchanged(candidate, updatedCandidate);
    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.APPROVED);
  }

  @Test
  void shouldOnlyResetInstitutionThatLosesCreator() {
    var creatorAtAddedInstitution = creatorAffiliatedWith(randomContributorId(), addedInstitution);
    var movedCreatorId = randomContributorId();
    var candidate =
        evaluateAndApproveBothInstitutions(
            existingCreator,
            creatorAtAddedInstitution,
            creatorAffiliatedWith(movedCreatorId, addedInstitution));

    var updatedCandidate =
        evaluate(
            existingCreator,
            creatorAtAddedInstitution,
            creatorAffiliatedWith(movedCreatorId, firstUnresolvedUnit));

    assertThatPointsForExistingInstitutionAreUnchanged(candidate, updatedCandidate);
    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.APPROVED);
  }

  @Test
  void shouldOnlyResetInstitutionWhereCreatorIsReplacedWithoutChangedPoints() {
    var candidate =
        evaluateAndApproveBothInstitutions(
            existingCreator, creatorAffiliatedWith(randomContributorId(), addedInstitution));

    var updatedCandidate =
        evaluate(existingCreator, creatorAffiliatedWith(randomContributorId(), addedInstitution));

    assertThat(updatedCandidate.getPointValueForInstitution(addedInstitution.id()))
        .isEqualTo(candidate.getPointValueForInstitution(addedInstitution.id()));
    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.APPROVED);
  }

  @Test
  void shouldOnlyResetInstitutionWhereVerifiedCreatorIsReplacedByUnverifiedCreator() {
    evaluateAndApproveBothInstitutions(
        existingCreator, creatorAffiliatedWith(randomContributorId(), addedInstitution));

    var updatedCandidate =
        evaluate(existingCreator, unverifiedCreatorAffiliatedWith(addedInstitution));

    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.APPROVED);
  }

  @Test
  void shouldOnlyResetInstitutionWhereUnverifiedCreatorBecomesVerified() {
    var candidate =
        evaluateAndApproveExistingInstitution(
            existingCreator, unverifiedCreatorAffiliatedWith(addedInstitution));
    scenario.updateApprovalStatus(
        candidate.identifier(), ApprovalStatus.REJECTED, addedInstitution.id());

    var updatedCandidate =
        evaluate(existingCreator, creatorAffiliatedWith(randomContributorId(), addedInstitution));

    assertThatApprovalsHaveStatus(updatedCandidate, ApprovalStatus.APPROVED);
  }

  @Test
  void shouldKeepApprovalAndDeleteApprovalOfInstitutionWithoutCreators() {
    var movedCreatorId = randomContributorId();
    evaluateAndApproveBothInstitutions(
        existingCreator, creatorAffiliatedWith(movedCreatorId, addedInstitution));

    var updatedCandidate =
        evaluate(existingCreator, creatorAffiliatedWith(movedCreatorId, firstUnresolvedUnit));

    assertThat(updatedCandidate.approvals()).containsOnlyKeys(existingInstitution.id());
    assertThat(updatedCandidate.getApprovalStatus(existingInstitution.id()))
        .isEqualTo(ApprovalStatus.APPROVED);
  }

  @Test
  void shouldLogAddedCreatorAndPreviousStatusWhenApprovalIsReset() {
    evaluateAndApproveExistingInstitution(existingCreator);
    var logRecorder = LogRecorder.forRoot(MovedOrganizationEvaluationTest.class);

    var addedCreatorId = randomContributorId();
    evaluate(existingCreator, creatorAffiliatedWith(addedCreatorId, existingInstitution));

    var expectedCreatorChange =
        "creatorsAdded=[%s (%s)], creatorsRemoved=[], creatorsChanged=[]"
            .formatted(
                UriWrapper.fromUri(addedCreatorId).getLastPathElement(),
                identifierOf(existingInstitution));
    assertThat(logRecorder.asString())
        .contains(expectedCreatorChange)
        .contains("resetReasons=[CREATORS]", "creatorShares=1->2")
        .contains("reset=[%s: APPROVED".formatted(identifierOf(existingInstitution)));
  }

  @Test
  void shouldLogKeptApprovalWhenOnlyNewInstitutionIsAdded() {
    var creatorId = randomContributorId();
    evaluateAndApproveExistingInstitution(
        creatorAffiliatedWith(creatorId, existingInstitution, firstUnresolvedUnit));
    var logRecorder = LogRecorder.forRoot(MovedOrganizationEvaluationTest.class);

    evaluate(
        creatorAffiliatedWith(
            creatorId, existingInstitution, addedInstitution.hasPart().getFirst()));

    assertThat(logRecorder.asString())
        .contains("resetReasons=[CREATORS, POINTS]", "creatorShares=2->2")
        .contains(
            "creatorsChanged=[%s: ".formatted(UriWrapper.fromUri(creatorId).getLastPathElement()))
        .contains("kept=[%s: APPROVED".formatted(identifierOf(existingInstitution)));
  }

  @Test
  void shouldLogRemovedInstitutionWhenItsCreatorIsRemoved() {
    evaluate(existingCreator, creatorAffiliatedWith(randomContributorId(), addedInstitution));
    var logRecorder = LogRecorder.forRoot(MovedOrganizationEvaluationTest.class);

    evaluate(existingCreator);

    assertThat(logRecorder.asString())
        .contains("removed=[%s: PENDING".formatted(identifierOf(addedInstitution)));
  }

  private static String identifierOf(Organization organization) {
    return UriWrapper.fromUri(organization.id()).getLastPathElement();
  }

  private static SampleExpandedContributor creatorAffiliatedWith(
      URI creatorId, Organization... affiliations) {
    return creatorBuilder(affiliations)
        .withId(creatorId)
        .withVerificationStatus("Verified")
        .build();
  }

  private static SampleExpandedContributor unverifiedCreatorAffiliatedWith(
      Organization... affiliations) {
    return unverifiedCreatorWithName(randomString(), affiliations);
  }

  private static SampleExpandedContributor unverifiedCreatorWithName(
      String name, Organization... affiliations) {
    return creatorBuilder(affiliations)
        .withNames(List.of(name))
        .withVerificationStatus("NotVerified")
        .build();
  }

  private static SampleExpandedContributor.Builder creatorBuilder(Organization... affiliations) {
    var expandedAffiliations =
        Stream.of(affiliations)
            .map(SampleExpandedPublicationFactory::mapOrganizationToAffiliation)
            .toList();
    return SampleExpandedContributor.builder()
        .withNames(List.of(randomString()))
        .withRole("Creator")
        .withOrcId(randomUri())
        .withAffiliations(expandedAffiliations);
  }

  private Candidate evaluateAndApproveExistingInstitution(SampleExpandedContributor... creators) {
    var candidate = evaluate(creators);
    return scenario.updateApprovalStatus(
        candidate.identifier(), ApprovalStatus.APPROVED, existingInstitution.id());
  }

  private Candidate evaluateAndApproveBothInstitutions(SampleExpandedContributor... creators) {
    var candidate = evaluateAndApproveExistingInstitution(creators);
    return scenario.updateApprovalStatus(
        candidate.identifier(), ApprovalStatus.APPROVED, addedInstitution.id());
  }

  private Candidate evaluate(SampleExpandedContributor... creators) {
    var publication =
        factory.getExpandedPublicationBuilder().withContributors(List.of(creators)).build();
    handleEvaluation(publication.toJsonString());
    return candidateService.getCandidateByPublicationId(factory.getPublicationId());
  }

  private void assertThatPointsForExistingInstitutionAreUnchanged(
      Candidate candidate, Candidate updatedCandidate) {
    assertThat(updatedCandidate.getPointValueForInstitution(existingInstitution.id()))
        .isEqualTo(candidate.getPointValueForInstitution(existingInstitution.id()));
  }

  private void assertThatApprovalsHaveStatus(
      Candidate candidate, ApprovalStatus expectedStatusForExistingInstitution) {
    assertThat(candidate.approvals()).hasSize(2);
    assertThat(candidate.approvals().get(existingInstitution.id()).status())
        .isEqualTo(expectedStatusForExistingInstitution);
    assertThat(candidate.approvals().get(addedInstitution.id()).status())
        .isEqualTo(ApprovalStatus.PENDING);
  }
}

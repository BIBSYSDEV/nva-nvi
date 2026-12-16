package no.sikt.nva.nvi.events.evaluator;

import static no.sikt.nva.nvi.common.SampleExpandedPublicationFactory.mapOrganizationToAffiliation;
import static no.sikt.nva.nvi.common.db.PeriodRepositoryFixtures.setupOpenPeriod;
import static no.sikt.nva.nvi.common.model.ContributorFixtures.ROLE_CREATOR;
import static no.sikt.nva.nvi.common.model.ContributorFixtures.unverifiedCreatorFrom;
import static no.sikt.nva.nvi.common.model.ContributorFixtures.verifiedCreatorFrom;
import static no.sikt.nva.nvi.common.model.PageCountFixtures.PAGE_NUMBER_AS_DTO;
import static no.sikt.nva.nvi.common.model.PageCountFixtures.PAGE_RANGE_AS_DTO;
import static no.sikt.nva.nvi.common.model.PublicationDateFixtures.randomPublicationDate;
import static no.sikt.nva.nvi.test.TestConstants.ACADEMIC_ARTICLE;
import static no.sikt.nva.nvi.test.TestConstants.ACADEMIC_CHAPTER;
import static no.sikt.nva.nvi.test.TestConstants.ACADEMIC_COMMENTARY;
import static no.sikt.nva.nvi.test.TestConstants.ACADEMIC_LITERATURE_REVIEW;
import static no.sikt.nva.nvi.test.TestConstants.ACADEMIC_MONOGRAPH;
import static no.sikt.nva.nvi.test.TestConstants.COUNTRY_CODE_NORWAY;
import static no.sikt.nva.nvi.test.TestConstants.COUNTRY_CODE_SWEDEN;
import static no.sikt.nva.nvi.test.TestConstants.JOURNAL_TYPE;
import static no.sikt.nva.nvi.test.TestConstants.LEVEL_ONE;
import static no.sikt.nva.nvi.test.TestConstants.PUBLISHER_TYPE;
import static no.sikt.nva.nvi.test.TestConstants.SERIES_TYPE;
import static no.unit.nva.testutils.RandomDataGenerator.randomIsbn13;
import static no.unit.nva.testutils.RandomDataGenerator.randomUri;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

import java.net.URI;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import no.sikt.nva.nvi.common.SampleExpandedPublicationFactory;
import no.sikt.nva.nvi.common.client.model.Organization;
import no.sikt.nva.nvi.common.dto.ContributorRole;
import no.sikt.nva.nvi.common.dto.PageCountDto;
import no.sikt.nva.nvi.common.model.NviCreator;
import no.sikt.nva.nvi.test.SampleAdditionalIdentifier;
import no.sikt.nva.nvi.test.SampleExpandedContributor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class EvaluateNviCandidateWithSyntheticDataTest extends EvaluationTest {

  private static final String STATUS_UNREVISED = "Unrevised";
  private static final String STATUS_REVISED = "Revised";
  private SampleExpandedPublicationFactory factory;
  private Organization nviOrganization;
  private Organization nonNviOrganization;
  private URI publicationId;

  private static Stream<Arguments> isbnRequiringTypeProvider() {
    return Stream.of(Arguments.of("AcademicChapter", "AcademicMonograph", "AcademicCommentary"));
  }

  @BeforeEach
  void setup() {
    var publicationDate = randomPublicationDate();
    setupOpenPeriod(scenario, publicationDate.year());
    factory = new SampleExpandedPublicationFactory().withPublicationDate(publicationDate);
    publicationId = factory.getPublicationId();

    // Set up default organizations suitable for most test cases
    nviOrganization = factory.setupTopLevelOrganization(COUNTRY_CODE_NORWAY, true);
    nonNviOrganization = factory.setupTopLevelOrganization(COUNTRY_CODE_SWEDEN, false);
    mockGetAllCustomersResponse(factory.getCustomerOrganizations());
  }

  // The parser must be able to handle documents with 10 000 contributors in 300 seconds.
  // This test case is a bit smaller to avoid slow builds in CI.
  @ParameterizedTest
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  @ValueSource(ints = {100, 1_000, 5_000})
  void shouldParseDocumentWithManyContributorsWithinTimeOut(int numberOfForeignContributors) {
    var numberOfNorwegianContributors = 10;
    var publication =
        factory
            .withCreatorsAffiliatedWith(numberOfNorwegianContributors, nviOrganization)
            .withCreatorsAffiliatedWith(numberOfForeignContributors, nonNviOrganization);

    var expectedCreatorShares = numberOfNorwegianContributors + numberOfForeignContributors;
    handleEvaluation(publication);

    var candidate = candidateService.getCandidateByPublicationId(publication.getPublicationId());
    assertThat(candidate.getCreatorShareCount()).isEqualTo(expectedCreatorShares);
  }

  @Test
  void shouldPersistTopLevelOrganizations() {
    var nviOrganization2 = factory.setupTopLevelOrganization(COUNTRY_CODE_NORWAY, true);
    factory
        .withContributor(verifiedCreatorFrom(nviOrganization))
        .withContributor(verifiedCreatorFrom(nviOrganization2.hasPart().getFirst()));

    handleEvaluation(factory);

    var candidate = candidateService.getCandidateByPublicationId(factory.getPublicationId());
    var actualTopLevelOrganizations = candidate.publicationDetails().topLevelOrganizations();
    var expectedTopLevelOrganizations = List.of(nviOrganization, nviOrganization2);

    assertThat(actualTopLevelOrganizations)
        .usingRecursiveComparison()
        .ignoringCollectionOrder()
        .isEqualTo(expectedTopLevelOrganizations);
  }

  @Test
  void shouldKeepCandidateAndApprovalsWhenOlderVersionIsEvaluatedAfterNewerVersion() {
    factory.withContributor(verifiedCreatorFrom(nviOrganization));
    var newerModifiedDate = Instant.now();
    var olderModifiedDate = newerModifiedDate.minusSeconds(60);
    var publishedVersion =
        factory.getExpandedPublicationBuilder().withModifiedDate(newerModifiedDate.toString());
    var olderDraftVersion =
        factory
            .getExpandedPublicationBuilder()
            .withStatus("DRAFT")
            .withModifiedDate(olderModifiedDate.toString());

    handleEvaluation(publishedVersion.build().toJsonString());
    handleEvaluation(olderDraftVersion.build().toJsonString());

    assertThatPublicationIsValidCandidate(publicationId);
    var candidate = candidateService.getCandidateByPublicationId(publicationId);
    assertThat(candidate.approvals()).containsOnlyKeys(nviOrganization.id());
    assertThat(candidate.publicationDetails().modifiedDate()).isEqualTo(newerModifiedDate);
  }

  @Test
  void shouldKeepNonCandidateWhenOlderPublishedVersionIsEvaluatedAfterNewerUnpublishedVersion() {
    factory.withContributor(verifiedCreatorFrom(nviOrganization));
    var firstModifiedDate = Instant.now().minusSeconds(120);
    var firstPublishedVersion =
        factory.getExpandedPublicationBuilder().withModifiedDate(firstModifiedDate.toString());
    var delayedPublishedVersion =
        factory
            .getExpandedPublicationBuilder()
            .withModifiedDate(firstModifiedDate.plusSeconds(60).toString());
    var latestUnpublishedVersion =
        factory
            .getExpandedPublicationBuilder()
            .withStatus("UNPUBLISHED")
            .withModifiedDate(firstModifiedDate.plusSeconds(120).toString());

    handleEvaluation(firstPublishedVersion.build().toJsonString());
    handleEvaluation(latestUnpublishedVersion.build().toJsonString());
    handleEvaluation(delayedPublishedVersion.build().toJsonString());

    assertThatPublicationIsNonCandidate(publicationId);
  }

  @Test
  void shouldPersistHandleFromHandleField() {
    var expectedHandle = randomUri();
    factory.withContributor(verifiedCreatorFrom(nviOrganization)).withHandle(expectedHandle);

    handleEvaluation(factory);

    var candidate = candidateService.getCandidateByPublicationId(publicationId);

    assertThat(candidate.publicationDetails().handles()).containsExactly(expectedHandle);
  }

  @Test
  void shouldPersistAllHandlesFromAdditionalIdentifiers() {
    var handles = List.of(randomUri(), randomUri());
    factory
        .withContributor(verifiedCreatorFrom(nviOrganization))
        .withAdditionalIdentifiers(
            handles.stream()
                .map(EvaluateNviCandidateWithSyntheticDataTest::toHandleIdentifier)
                .toList());

    handleEvaluation(factory);

    var candidate = candidateService.getCandidateByPublicationId(publicationId);
    assertThat(candidate.publicationDetails().handles())
        .containsExactlyInAnyOrderElementsOf(handles);
  }

  @Test
  void shouldExcludeNonCreatorWithSameId() {
    var author = verifiedCreatorFrom(nviOrganization);
    var nviOrganization2 = factory.setupTopLevelOrganization(COUNTRY_CODE_NORWAY, true);
    var editor =
        author
            .copy()
            .withRole(ContributorRole.EDITOR)
            .withAffiliations(List.of(nviOrganization2))
            .build();
    factory.withContributor(author).withContributor(editor);

    handleEvaluation(factory);

    var candidate = candidateService.getCandidateByPublicationId(publicationId);
    assertThat(candidate.getInstitutionPoints()).hasSize(1);
    assertThat(candidate.getInstitutionPoints(nviOrganization.id())).isNotEmpty();
  }

  @Test
  void shouldRejectPublicationWithSameCreatorListedMoreThanOnce() {
    var author = verifiedCreatorFrom(nviOrganization);
    var nviOrganization2 = factory.setupTopLevelOrganization(COUNTRY_CODE_NORWAY, true);
    var sameAuthorAtOtherInstitution =
        author.copy().withAffiliations(List.of(nviOrganization2)).build();
    factory.withContributor(author).withContributor(sameAuthorAtOtherInstitution);

    handleEvaluation(factory);

    assertThatNoCandidateExistsForPublication(publicationId);
  }

  @Test
  void shouldPersistHandlesFromHandleFieldAndAdditionalIdentifiers() {
    var handle = randomUri();
    var additionalIdentifierHandle = randomUri();
    factory
        .withContributor(verifiedCreatorFrom(nviOrganization))
        .withHandle(handle)
        .withAdditionalIdentifiers(List.of(toHandleIdentifier(additionalIdentifierHandle)));

    handleEvaluation(factory);

    var candidate = candidateService.getCandidateByPublicationId(publicationId);
    assertThat(candidate.publicationDetails().handles())
        .containsExactlyInAnyOrder(handle, additionalIdentifierHandle);
  }

  private static SampleAdditionalIdentifier toHandleIdentifier(URI handle) {
    return new SampleAdditionalIdentifier("HandleIdentifier", handle.toString());
  }

  @Test
  void shouldPersistAbstractText() {
    var expectedAbstract = "Lorem ipsum";
    var publication =
        factory
            .withContributor(verifiedCreatorFrom(nviOrganization))
            .getExpandedPublicationBuilder()
            .withAbstract(expectedAbstract)
            .build()
            .toJsonString();

    handleEvaluation(publication);

    var candidate = candidateService.getCandidateByPublicationId(publicationId);
    assertThat(candidate.publicationDetails().abstractText()).isEqualTo(expectedAbstract);
  }

  @ParameterizedTest
  @MethodSource("pageCountProvider")
  void shouldPersistPageCount(
      PageCountDto expectedPageCount, String publicationType, String channelType) {
    var publication =
        factory
            .withContributor(verifiedCreatorFrom(nviOrganization))
            .withPublicationChannel(channelType, LEVEL_ONE)
            .getExpandedPublicationBuilder()
            .withAbstract("Lorem ipsum")
            .withInstanceType(publicationType)
            .withPageCount(
                expectedPageCount.first(), expectedPageCount.last(), expectedPageCount.total())
            .build()
            .toJsonString();

    handleEvaluation(publication);

    var candidate = candidateService.getCandidateByPublicationId(publicationId);
    assertThat(candidate.publicationDetails().pageCount().toPageCountDto())
        .isEqualTo(expectedPageCount);
  }

  @Test
  void shouldHandleContributorsWithMissingVerificationStatus() {
    var unverifiedCreator = unverifiedCreatorFrom(nviOrganization);
    var invalidCreator = createContributorWithoutVerificationStatus();
    var publication = factory.withContributor(unverifiedCreator).withContributor(invalidCreator);

    handleEvaluation(publication);

    var candidate = candidateService.getCandidateByPublicationId(publicationId);
    assertThat(candidate.publicationDetails().unverifiedCreators())
        .hasSize(2)
        .noneMatch(NviCreator::isVerified)
        .extracting(NviCreator::name)
        .containsExactlyInAnyOrder(unverifiedCreator.name(), invalidCreator.names().getFirst());
  }

  @Test
  void shouldHandleDuplicateContributorWithMultipleRoles() {
    var expandedAffiliations = List.of(mapOrganizationToAffiliation(nviOrganization));
    var contributorBuilder =
        SampleExpandedContributor.builder()
            .withId(randomUri())
            .withOrcId(randomUri())
            .withVerificationStatus("Verified")
            .withAffiliations(expandedAffiliations);
    var creator = contributorBuilder.withRole("Creator").build();
    var nonCreator = contributorBuilder.withRole("NonCreator").build();
    var publication = factory.withContributor(creator).withContributor(nonCreator);

    handleEvaluation(publication);

    var candidate = candidateService.getCandidateByPublicationId(publicationId);
    assertThat(candidate.publicationDetails().nviCreators()).hasSize(1);
    assertThat(candidate.publicationDetails().verifiedCreators())
        .hasSize(1)
        .extracting("id")
        .containsExactly(creator.id());
  }

  @Test
  void shouldHandleDuplicateContributorWithMultipleVerificationStatuses() {
    var expandedAffiliations = List.of(mapOrganizationToAffiliation(nviOrganization));
    var contributorBuilder =
        SampleExpandedContributor.builder()
            .withId(randomUri())
            .withVerificationStatus(List.of("Verified", "NotVerified"))
            .withAffiliations(expandedAffiliations);
    var creator = contributorBuilder.withRole("Creator").build();
    var nonCreator = contributorBuilder.withRole("NonCreator").build();
    var publication =
        factory
            .withContributor(creator)
            .withContributor(nonCreator)
            .getExpandedPublication()
            .toJsonString();

    handleEvaluation(publication);

    var candidate = candidateService.getCandidateByPublicationId(publicationId);
    assertThat(candidate.publicationDetails().nviCreators()).hasSize(1);
    assertThat(candidate.publicationDetails().verifiedCreators())
        .hasSize(1)
        .extracting("id")
        .containsExactly(creator.id());
  }

  @Test
  void shouldThrowExceptionWhenChannelIsMalformed() {
    var publication =
        factory
            .withPublicationChannel(JOURNAL_TYPE, LEVEL_ONE)
            .withPublicationChannel(JOURNAL_TYPE, null);

    assertThat(catchThrowable(() -> handleEvaluation(publication)))
        .isInstanceOf(RuntimeException.class)
        .hasMessageContaining("Required field 'scientificValue' is null");
  }

  @ParameterizedTest
  @MethodSource("isbnRequiringTypeProvider")
  void shouldEvaluateAsNonCandidateWhenPublicationRequiringIsbnIsWithoutIsbn(
      String publicationType) {
    var publication =
        factory
            .withPublicationType(publicationType)
            .withContributor(verifiedCreatorFrom(nviOrganization))
            .withPublicationChannel(PUBLISHER_TYPE, LEVEL_ONE)
            .withIsbnList(Collections.emptyList());

    handleEvaluation(publication);

    assertThatNoCandidateExistsForPublication(publicationId);
  }

  @ParameterizedTest
  @MethodSource("isbnRequiringTypeProvider")
  void shouldEvaluateAsCandidateResourcesRequiringIsbnWithIsbn(String publicationType) {
    var publication =
        factory
            .withPublicationType(publicationType)
            .withContributor(verifiedCreatorFrom(nviOrganization))
            .withPublicationChannel(PUBLISHER_TYPE, LEVEL_ONE)
            .withIsbnList(List.of(randomIsbn13()));

    handleEvaluation(publication);

    assertThatPublicationIsValidCandidate(publicationId);
  }

  private static Stream<Arguments> pageCountProvider() {
    return Stream.of(
        argumentSet(
            "Monograph with page count", PAGE_NUMBER_AS_DTO, ACADEMIC_MONOGRAPH, SERIES_TYPE),
        argumentSet("Article with page range", PAGE_RANGE_AS_DTO, ACADEMIC_ARTICLE, JOURNAL_TYPE));
  }

  private SampleExpandedContributor createContributorWithoutVerificationStatus() {
    var expandedAffiliations = List.of(mapOrganizationToAffiliation(nviOrganization));
    return SampleExpandedContributor.builder()
        .withId(randomUri())
        .withRole(ROLE_CREATOR.getValue())
        .withAffiliations(expandedAffiliations)
        .build();
  }

  @Nested
  class RevisionStatusTests {

    @ParameterizedTest
    @ValueSource(strings = {ACADEMIC_ARTICLE, ACADEMIC_LITERATURE_REVIEW})
    void shouldAllowUnrevisedJournalPublication(String publicationType) {
      var publication =
          factory
              .withPublicationType(publicationType)
              .withContributor(verifiedCreatorFrom(nviOrganization))
              .withPublicationChannel(JOURNAL_TYPE, LEVEL_ONE)
              .withRevisionStatus(STATUS_UNREVISED);

      handleEvaluation(publication);

      assertThatPublicationIsValidCandidate(publication.getPublicationId());
    }

    @ParameterizedTest
    @ValueSource(strings = {ACADEMIC_ARTICLE, ACADEMIC_LITERATURE_REVIEW})
    void shouldRejectRevisedJournalPublication(String publicationType) {
      var publication =
          factory
              .withPublicationType(publicationType)
              .withContributor(verifiedCreatorFrom(nviOrganization))
              .withPublicationChannel(JOURNAL_TYPE, LEVEL_ONE)
              .withRevisionStatus(STATUS_REVISED);

      handleEvaluation(publication);

      assertThatNoCandidateExistsForPublication(publication.getPublicationId());
    }

    @ParameterizedTest
    @ValueSource(strings = {ACADEMIC_MONOGRAPH, ACADEMIC_COMMENTARY, ACADEMIC_CHAPTER})
    void shouldAllowUnrevisedNonJournalPublication(String publicationType) {
      var publication =
          factory
              .withPublicationType(publicationType)
              .withContributor(verifiedCreatorFrom(nviOrganization))
              .withPublicationChannel(PUBLISHER_TYPE, LEVEL_ONE)
              .withRevisionStatus(STATUS_UNREVISED);

      handleEvaluation(publication);

      assertThatPublicationIsValidCandidate(publication.getPublicationId());
    }

    @ParameterizedTest
    @ValueSource(strings = {ACADEMIC_MONOGRAPH, ACADEMIC_COMMENTARY, ACADEMIC_CHAPTER})
    void shouldRejectRevisedNonJournalPublication(String publicationType) {
      var publication =
          factory
              .withPublicationType(publicationType)
              .withContributor(verifiedCreatorFrom(nviOrganization))
              .withPublicationChannel(PUBLISHER_TYPE, LEVEL_ONE)
              .withRevisionStatus(STATUS_REVISED);

      handleEvaluation(publication);

      assertThatNoCandidateExistsForPublication(publication.getPublicationId());
    }
  }
}

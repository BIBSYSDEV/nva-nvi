package no.sikt.nva.nvi.events.evaluator;

import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static no.sikt.nva.nvi.common.dto.PublicationDetailsDto.fromPublicationDto;
import static no.sikt.nva.nvi.events.evaluator.calculator.CreatorVerificationUtil.getNviCreatorsWithNviInstitutions;
import static nva.commons.core.attempt.Try.attempt;

import java.net.URI;
import java.time.Instant;
import java.time.Year;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import no.sikt.nva.nvi.common.S3StorageReader;
import no.sikt.nva.nvi.common.StorageReader;
import no.sikt.nva.nvi.common.client.model.Organization;
import no.sikt.nva.nvi.common.dto.PublicationDateDto;
import no.sikt.nva.nvi.common.dto.PublicationDto;
import no.sikt.nva.nvi.common.dto.UpsertNonNviCandidateRequest;
import no.sikt.nva.nvi.common.dto.UpsertNviCandidateRequest;
import no.sikt.nva.nvi.common.exceptions.ValidationException;
import no.sikt.nva.nvi.common.model.Customer;
import no.sikt.nva.nvi.common.model.NviCreator;
import no.sikt.nva.nvi.common.service.CandidateService;
import no.sikt.nva.nvi.common.service.model.Candidate;
import no.sikt.nva.nvi.common.service.model.CandidateAndPeriods;
import no.sikt.nva.nvi.events.model.CandidateEvaluatedMessage;
import no.sikt.nva.nvi.publication.PublicationLoaderService;
import no.unit.nva.clients.IdentityServiceClient;
import no.unit.nva.clients.IdentityServiceException;
import nva.commons.core.Environment;
import nva.commons.core.JacocoGenerated;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class EvaluatorService {

  private static final Logger LOGGER = LoggerFactory.getLogger(EvaluatorService.class);
  private static final String EXPANDED_RESOURCES_BUCKET = "EXPANDED_RESOURCES_BUCKET";
  private static final String NVI_CANDIDATE_MESSAGE =
      "Evaluated publication with id {} as NviCandidate.";
  private static final String NON_NVI_CANDIDATE_MESSAGE =
      "Evaluated publication with id {} as NonNviCandidate.";
  private static final String SKIPPED_EVALUATION_MESSAGE =
      "Skipping evaluation of publication with id {}.";
  private static final String MALFORMED_DATE_MESSAGE =
      "Skipping evaluation due to invalid year format {}.";
  private static final String REPORTED_CANDIDATE_MESSAGE =
      "Publication is already reported and cannot be updated.";
  private static final String CLOSED_PERIOD_CANDIDATE_MESSAGE =
      "Candidate is in a closed period and cannot be updated.";
  private static final String STALE_PUBLICATION_MESSAGE =
      "Publication modified {} is older than the version the candidate was evaluated from,"
          + " modified {}.";
  private final CandidateService candidateService;
  private final IdentityServiceClient identityServiceClient;
  private final PublicationLoaderService publicationLoader;

  public EvaluatorService(
      IdentityServiceClient identityServiceClient,
      StorageReader<URI> storageReader,
      CandidateService candidateService) {
    this.candidateService = candidateService;
    this.identityServiceClient = identityServiceClient;
    this.publicationLoader = new PublicationLoaderService(storageReader);
  }

  @JacocoGenerated
  public static EvaluatorService defaultEvaluatorService() {
    return new EvaluatorService(
        IdentityServiceClient.unauthorizedIdentityServiceClient(),
        new S3StorageReader(new Environment().readEnv(EXPANDED_RESOURCES_BUCKET)),
        CandidateService.defaultCandidateService());
  }

  private Map<URI, Customer> getAllCustomers() {
    try {
      return identityServiceClient.getAllCustomers().customers().stream()
          .filter(customer -> nonNull(customer.cristinId()))
          .map(Customer::fromCustomerDto)
          .collect(Collectors.toMap(Customer::cristinId, Function.identity()));
    } catch (IdentityServiceException exception) {
      LOGGER.error("Failed to fetch customer list", exception);
      throw new RuntimeException(exception);
    }
  }

  public Optional<CandidateEvaluatedMessage> evaluateCandidacy(URI publicationBucketUri) {
    var publication = publicationLoader.extractAndTransform(publicationBucketUri);
    LOGGER.info("Evaluating publication with ID: {}", publication.id());

    var candidateAndPeriods =
        candidateService.findCandidateAndPeriodsByPublicationId(publication.id());
    if (shouldSkipEvaluation(candidateAndPeriods, publication)) {
      LOGGER.info(SKIPPED_EVALUATION_MESSAGE, publication.id());
      return Optional.empty();
    }

    // Check that the publication meets the basic requirements to be a candidate
    if (isNonCandidate(publication)) {
      return createNonNviCandidateMessage(publication);
    }

    // Check that the publication has NVI creators
    var customers = getAllCustomers();
    var creators = getNviCreatorsWithNviInstitutions(customers, publication);
    if (creators.isEmpty()) {
      LOGGER.info("Publication has no NVI creators");
      return createNonNviCandidateMessage(publication);
    }

    // Check that the publication can be a candidate in the target period
    if (!canEvaluateInPeriod(candidateAndPeriods, publication.publicationDate())) {
      LOGGER.info("Publication is not applicable in the target period");
      return createNonNviCandidateMessage(publication);
    }

    var nviCandidate =
        constructNviCandidate(publication, publicationBucketUri, creators, customers);
    return createNviCandidateMessage(nviCandidate);
  }

  private boolean shouldSkipEvaluation(
      CandidateAndPeriods candidateAndPeriods, PublicationDto publication) {
    if (hasInvalidPublicationYear(publication)) {
      LOGGER.warn(MALFORMED_DATE_MESSAGE, publication.publicationDate());
      return true;
    }

    if (isReportedCandidate(candidateAndPeriods)) {
      LOGGER.warn(REPORTED_CANDIDATE_MESSAGE);
      return true;
    }

    // Freeze any existing candidate in a closed period: closed-period numbers must never change,
    // so it is neither stripped in place nor moved out by a publication edit.
    if (isExistingCandidateInClosedPeriod(candidateAndPeriods)) {
      LOGGER.info(CLOSED_PERIOD_CANDIDATE_MESSAGE);
      return true;
    }

    if (isOlderThanEvaluatedVersion(candidateAndPeriods, publication)) {
      LOGGER.info(
          STALE_PUBLICATION_MESSAGE,
          publication.modifiedDate(),
          findEvaluatedModifiedDate(candidateAndPeriods).orElse(null));
      return true;
    }
    return false;
  }

  private boolean isNonCandidate(PublicationDto publication) {
    try {
      publication.validate();
    } catch (ValidationException e) {
      LOGGER.info("Publication failed validation: {}", e.getMessage());
      return true;
    }

    if (!isPublished(publication)) {
      LOGGER.info("Publication status is not 'published': {}", publication.status());
      return true;
    }

    if (!publication.isApplicable()) {
      LOGGER.info("Publication is not applicable");
      return true;
    }

    return false;
  }

  private boolean isPublished(PublicationDto publication) {
    return nonNull(publication.status()) && "published".equalsIgnoreCase(publication.status());
  }

  private static boolean isReportedCandidate(CandidateAndPeriods candidateAndPeriods) {
    return candidateAndPeriods.getCandidate().map(Candidate::isReported).orElse(false);
  }

  private static boolean isExistingCandidateInClosedPeriod(
      CandidateAndPeriods candidateAndPeriods) {
    return candidateAndPeriods.getCandidate().map(Candidate::isInClosedPeriod).orElse(false);
  }

  private static boolean isOlderThanEvaluatedVersion(
      CandidateAndPeriods candidateAndPeriods, PublicationDto publication) {
    return findEvaluatedModifiedDate(candidateAndPeriods)
        .filter(evaluatedModifiedDate -> nonNull(publication.modifiedDate()))
        .map(evaluatedModifiedDate -> evaluatedModifiedDate.isAfter(publication.modifiedDate()))
        .orElse(false);
  }

  private static Optional<Instant> findEvaluatedModifiedDate(
      CandidateAndPeriods candidateAndPeriods) {
    return candidateAndPeriods
        .getCandidate()
        .map(candidate -> candidate.publicationDetails().modifiedDate());
  }

  private boolean canEvaluateInPeriod(
      CandidateAndPeriods candidateAndPeriods, PublicationDateDto publicationDate) {
    var optionalPeriod = candidateAndPeriods.getPeriod(publicationDate.year());
    return optionalPeriod.isPresent() && !optionalPeriod.get().isClosed();
  }

  private UpsertNviCandidateRequest constructNviCandidate(
      PublicationDto publicationDto,
      URI publicationBucketUri,
      Collection<NviCreator> creators,
      Map<URI, Customer> customers) {
    var pointCalculation = PointService.calculatePoints(publicationDto, creators, customers);
    var publicationDetails = fromPublicationDto(publicationDto);
    var topLevelNviOrganizations = getTopLevelNviOrganizations(creators);

    return UpsertNviCandidateRequest.builder()
        .withPublicationBucketUri(publicationBucketUri)
        .withPointCalculation(pointCalculation)
        .withPublicationDetails(publicationDetails)
        .withNviCreators(creators)
        .withTopLevelNviOrganizations(topLevelNviOrganizations)
        .build();
  }

  private static List<Organization> getTopLevelNviOrganizations(Collection<NviCreator> creators) {
    return creators.stream()
        .map(NviCreator::topLevelNviOrganizations)
        .flatMap(Collection::stream)
        .distinct()
        .toList();
  }

  private boolean hasInvalidPublicationYear(PublicationDto publication) {
    if (isNull(publication.publicationDate()) || isNull(publication.publicationDate().year())) {
      return true;
    }
    return attempt(() -> Year.parse(publication.publicationDate().year())).isFailure();
  }

  private Optional<CandidateEvaluatedMessage> createNonNviCandidateMessage(
      PublicationDto publication) {
    LOGGER.info(NON_NVI_CANDIDATE_MESSAGE, publication.id());
    var nonCandidate =
        new UpsertNonNviCandidateRequest(publication.id(), publication.modifiedDate());
    return Optional.of(CandidateEvaluatedMessage.builder().withCandidateType(nonCandidate).build());
  }

  private Optional<CandidateEvaluatedMessage> createNviCandidateMessage(
      UpsertNviCandidateRequest nviCandidate) {
    LOGGER.info(NVI_CANDIDATE_MESSAGE, nviCandidate.publicationId());
    return Optional.of(CandidateEvaluatedMessage.builder().withCandidateType(nviCandidate).build());
  }
}

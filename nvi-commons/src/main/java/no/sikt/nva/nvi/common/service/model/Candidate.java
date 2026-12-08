package no.sikt.nva.nvi.common.service.model;

import static java.util.Collections.emptyMap;
import static java.util.Objects.isNull;
import static java.util.Objects.nonNull;
import static java.util.function.Predicate.not;
import static no.sikt.nva.nvi.common.db.ReportStatus.REPORTED;
import static no.sikt.nva.nvi.common.service.exception.IllegalCandidateUpdateException.CANDIDATE_IN_CLOSED_PERIOD;
import static no.sikt.nva.nvi.common.service.exception.IllegalCandidateUpdateException.CANDIDATE_IS_REPORTED;
import static no.sikt.nva.nvi.common.service.exception.IllegalCandidateUpdateException.CANNOT_MOVE_CANDIDATE_TO_CLOSED_PERIOD;
import static no.sikt.nva.nvi.common.service.exception.IllegalCandidateUpdateException.CANNOT_UPDATE_CANDIDATE_IN_CLOSED_PERIOD;
import static no.sikt.nva.nvi.common.service.exception.IllegalCandidateUpdateException.NO_APPROVAL_FOUND;
import static no.sikt.nva.nvi.common.service.exception.IllegalCandidateUpdateException.NO_NOTE_FOUND;
import static no.sikt.nva.nvi.common.service.exception.IllegalCandidateUpdateException.PERIOD_IS_CLOSED;
import static no.sikt.nva.nvi.common.service.model.Approval.createNewApproval;
import static no.sikt.nva.nvi.common.service.model.ApprovalStatus.APPROVED;
import static no.sikt.nva.nvi.common.service.model.ApprovalStatus.PENDING;
import static no.sikt.nva.nvi.common.service.model.ApprovalStatus.REJECTED;
import static no.sikt.nva.nvi.common.utils.CollectionUtils.copyOfNullable;
import static no.sikt.nva.nvi.common.utils.DecimalUtils.adjustScaleAndRoundingMode;
import static nva.commons.core.ioutils.IoUtils.stringFromResources;

import java.math.BigDecimal;
import java.net.URI;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import no.sikt.nva.nvi.common.db.ApprovalStatusDao;
import no.sikt.nva.nvi.common.db.CandidateDao;
import no.sikt.nva.nvi.common.db.CandidateDao.DbCandidate;
import no.sikt.nva.nvi.common.db.NoteDao;
import no.sikt.nva.nvi.common.db.ReportStatus;
import no.sikt.nva.nvi.common.dto.UpsertNviCandidateRequest;
import no.sikt.nva.nvi.common.model.InstanceType;
import no.sikt.nva.nvi.common.model.NviCreator;
import no.sikt.nva.nvi.common.model.PointCalculation;
import no.sikt.nva.nvi.common.model.PublicationChannel;
import no.sikt.nva.nvi.common.model.UpdateApprovalRequest;
import no.sikt.nva.nvi.common.model.UpdateAssigneeRequest;
import no.sikt.nva.nvi.common.model.UpdateStatusRequest;
import no.sikt.nva.nvi.common.service.exception.IllegalCandidateUpdateException;
import no.sikt.nva.nvi.common.service.requests.CreateNoteRequest;
import no.sikt.nva.nvi.common.service.requests.DeleteNoteRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

// Should be refactored, technical debt task: https://sikt.atlassian.net/browse/NP-48093
@SuppressWarnings("PMD.CyclomaticComplexity")
public record Candidate(
    UUID identifier,
    boolean applicable,
    Map<URI, Approval> approvals,
    Map<UUID, Note> notes,
    NviPeriod period,
    PointCalculation pointCalculation,
    PublicationDetails publicationDetails,
    Instant createdDate,
    Instant modifiedDate,
    ReportStatus reportStatus,
    Instant reportedDate,
    Long revision,
    UUID version) {

  private static final Logger LOGGER = LoggerFactory.getLogger(Candidate.class);
  private static final String CONTEXT = stringFromResources(Path.of("nviCandidateContext.json"));
  private static final String PERIOD_CLOSED_MESSAGE =
      "Period is closed, perform actions on candidate is forbidden!";
  private static final String PERIOD_NOT_OPENED_MESSAGE =
      "Period is not opened yet, perform actions on candidate is forbidden!";

  public Candidate {
    approvals = copyOfNullable(approvals);
    notes = copyOfNullable(notes);
  }

  public static Candidate fromDao(
      CandidateDao candidateDao,
      Collection<ApprovalStatusDao> approvals,
      Collection<NoteDao> notes,
      NviPeriod period) {
    var dbCandidate = candidateDao.candidate();
    var version = Optional.ofNullable(candidateDao.version()).map(UUID::fromString).orElse(null);

    return new Builder()
        .withIdentifier(candidateDao.identifier())
        .withApplicable(dbCandidate.applicable())
        .withApprovals(mapToApprovalsMap(approvals))
        .withNotes(mapToNotesMap(notes))
        .withPeriod(period)
        .withPointCalculation(PointCalculation.from(dbCandidate.pointCalculation()))
        .withPublicationDetails(PublicationDetails.from(candidateDao))
        .withCreatedDate(dbCandidate.createdDate())
        .withModifiedDate(dbCandidate.modifiedDate())
        .withReportStatus(dbCandidate.reportStatus())
        .withReportedDate(dbCandidate.reportedDate())
        .withRevision(candidateDao.revision())
        .withVersion(version)
        .build();
  }

  public static Candidate fromRequest(
      UUID identifier, UpsertNviCandidateRequest request, NviPeriod targetPeriod) {
    if (targetPeriod.isClosed()) {
      throw new IllegalCandidateUpdateException(PERIOD_IS_CLOSED);
    }

    var approvals =
        request.pointCalculation().institutionPoints().stream()
            .map(InstitutionPoints::institutionId)
            .map(institutionId -> createNewApproval(identifier, institutionId))
            .collect(Collectors.toMap(Approval::institutionId, Function.identity()));
    var createdAt = Instant.now();
    return new Builder()
        .withIdentifier(identifier)
        .withApplicable(request.isApplicable())
        .withApprovals(approvals)
        .withPeriod(targetPeriod)
        .withPointCalculation(PointCalculation.from(request))
        .withPublicationDetails(PublicationDetails.from(request))
        .withCreatedDate(createdAt)
        .withModifiedDate(createdAt)
        .build();
  }

  public Candidate apply(UpsertNviCandidateRequest request, NviPeriod targetPeriod) {
    if (isReported()) {
      throw new IllegalCandidateUpdateException(CANDIDATE_IS_REPORTED);
    }
    if (isInClosedPeriod()) {
      throw new IllegalCandidateUpdateException(CANNOT_UPDATE_CANDIDATE_IN_CLOSED_PERIOD);
    }
    if (targetPeriod.isClosed()) {
      throw new IllegalCandidateUpdateException(CANNOT_MOVE_CANDIDATE_TO_CLOSED_PERIOD);
    }

    return this.copy()
        .withApplicable(request.isApplicable())
        .withPointCalculation(PointCalculation.from(request))
        .withPublicationDetails(PublicationDetails.from(request))
        .withPeriod(targetPeriod)
        .withModifiedDate(Instant.now())
        .build();
  }

  /**
   * Returns a copy of the Candidate with relevant fields removed/reset. Other data, such as
   * publication details and curator notes, is kept.
   */
  public Candidate updateToNonCandidate() {
    if (isReported()) {
      throw new IllegalCandidateUpdateException(CANDIDATE_IS_REPORTED);
    }
    if (isInClosedPeriod()) {
      throw new IllegalCandidateUpdateException(CANDIDATE_IN_CLOSED_PERIOD);
    }
    return copy()
        .withPeriod(null)
        .withApplicable(false)
        .withApprovals(emptyMap())
        .withModifiedDate(Instant.now())
        .build();
  }

  public boolean isReportable() {
    if (!applicable()) {
      LOGGER.warn("Candidate {} is not reportable: not applicable", identifier);
      return false;
    }
    if (isReported()) {
      LOGGER.warn("Candidate {} is not reportable: already reported", identifier);
      return false;
    }
    if (getGlobalApprovalStatus() != GlobalApprovalStatus.APPROVED) {
      LOGGER.warn(
          "Candidate {} is not reportable: global approval status is {}",
          identifier,
          getGlobalApprovalStatus());
      return false;
    }
    if (isNull(period()) || !period().isClosed()) {
      LOGGER.warn("Candidate {} is not reportable: period is not closed", identifier);
      return false;
    }
    return true;
  }

  public Candidate updateToReportedCandidate(Instant reportedDate) {
    if (!isReportable()) {
      throw new IllegalCandidateUpdateException("Candidate is not reportable");
    }
    return copy()
        .withReportStatus(REPORTED)
        .withReportedDate(reportedDate)
        .withModifiedDate(Instant.now())
        .build();
  }

  public CandidateDao toDao() {
    var dbPublication = publicationDetails.toDbPublication();
    var dbCandidate =
        DbCandidate.builder()
            .pointCalculation(pointCalculation.toDbPointCalculation())
            .publicationDetails(dbPublication)
            .applicable(applicable)
            .creators(dbPublication.creators())
            .createdDate(createdDate)
            .modifiedDate(modifiedDate)
            .reportStatus(reportStatus)
            .reportedDate(reportedDate)
            .build();
    var periodYear = getPeriod().map(NviPeriod::publishingYear).map(Object::toString).orElse(null);
    var daoVersion = getVersion().map(Object::toString).orElse(null);
    return CandidateDao.builder()
        .identifier(identifier)
        .candidate(dbCandidate)
        .revision(revision)
        .version(daoVersion)
        .periodYear(periodYear)
        .build();
  }

  public static String getJsonLdContext() {
    return CONTEXT;
  }

  /**
   * A candidate is considered "Applicable" if the publication itself fulfills the criteria for NVI
   * reporting. This is determined by facts such as the type of publication and level of the
   * publication channel. This does not take into account metadata such as approvals and status of
   * the relevant reporting period.
   */
  public boolean isApplicable() {
    return applicable;
  }

  public BigDecimal getPointValueForInstitution(URI institutionId) {
    return getInstitutionPoints(institutionId)
        .map(InstitutionPoints::institutionPoints)
        .orElse(null);
  }

  public InstanceType getPublicationType() {
    return pointCalculation.instanceType();
  }

  public Collection<InstitutionPoints> getInstitutionPoints() {
    return pointCalculation.institutionPoints();
  }

  // TODO: Make method return InstitutionPoints once we have migrated candidates from Cristin
  public Optional<InstitutionPoints> getInstitutionPoints(URI institutionId) {
    return getInstitutionPoints().stream()
        .filter(points -> points.institutionId().equals(institutionId))
        .findFirst();
  }

  public Optional<UUID> getVersion() {
    return Optional.ofNullable(version);
  }

  public Optional<NviPeriod> getPeriod() {
    return Optional.ofNullable(period());
  }

  public ApprovalStatus getApprovalStatus(URI organizationId) {
    var approval = approvals.get(organizationId);
    return nonNull(approval) ? approval.status() : ApprovalStatus.NONE;
  }

  public BigDecimal getBasePoints() {
    return pointCalculation.basePoints();
  }

  public BigDecimal getCollaborationFactor() {
    return pointCalculation.collaborationFactor();
  }

  public int getCreatorShareCount() {
    return pointCalculation.creatorShareCount();
  }

  public BigDecimal getTotalPoints() {
    return pointCalculation.totalPoints();
  }

  public boolean isReported() {
    return reportStatus == REPORTED;
  }

  public boolean isNotReportedInClosedPeriod() {
    return isInClosedPeriod() && !isReported();
  }

  public boolean isUnderReview() {
    return isInOpenPeriod() && !areAllApprovalsPending();
  }

  public boolean isPendingReview() {
    return isInOpenPeriod() && areAllApprovalsPending();
  }

  private boolean isInOpenPeriod() {
    return getPeriod().map(NviPeriod::isOpen).orElse(false);
  }

  public boolean isInClosedPeriod() {
    return getPeriod().map(NviPeriod::isClosed).orElse(false);
  }

  public GlobalApprovalStatus getGlobalApprovalStatus() {
    if (isDispute()) {
      return GlobalApprovalStatus.DISPUTE;
    } else if (areAnyApprovalsPending()) {
      return GlobalApprovalStatus.PENDING;
    } else if (areAllApprovalsApproved()) {
      return GlobalApprovalStatus.APPROVED;
    } else {
      return GlobalApprovalStatus.REJECTED;
    }
  }

  public PublicationChannel getPublicationChannel() {
    return pointCalculation.channel();
  }

  public Approval getApprovalWithUpdatedAssignee(UpdateAssigneeRequest request) {
    validateCandidateState();
    return getApproval(request).withAssignee(request);
  }

  public Approval getApprovalWithUpdatedStatus(UpdateStatusRequest request) {
    validateCandidateState();
    var currentApproval = getApproval(request);
    return currentApproval.withStatus(request);
  }

  private Approval getApproval(UpdateApprovalRequest request) {
    return Optional.ofNullable(approvals.get(request.institutionId()))
        .orElseThrow(() -> new IllegalCandidateUpdateException(NO_APPROVAL_FOUND));
  }

  public NoteCreationResult createNote(CreateNoteRequest input) {
    validateCandidateState();
    var note = Note.fromRequest(input, identifier);
    var updatedApproval = assignUserToApprovalIfUnassigned(input.username(), input.institutionId());

    return new NoteCreationResult(note, updatedApproval);
  }

  public Note getNoteForDeletion(DeleteNoteRequest request) {
    validateCandidateState();
    var note =
        Optional.ofNullable(notes.get(request.noteId()))
            .orElseThrow(() -> new IllegalCandidateUpdateException(NO_NOTE_FOUND));
    note.validateOwner(request.username());
    return note;
  }

  public URI getPublicationId() {
    return publicationDetails.publicationId();
  }

  // TODO: This should return Set<URI>
  public List<URI> getNviCreatorAffiliations() {
    return List.copyOf(publicationDetails.getNviCreatorAffiliations());
  }

  public static List<InstitutionPoints> getInstitutionsToReset(
      UpsertNviCandidateRequest request, Candidate currentCandidate, Candidate updatedCandidate) {
    var creatorsOrInstitutionsAreUpdated =
        creatorsOrInstitutionsAreUpdated(request, currentCandidate);
    return updatedCandidate.getInstitutionPoints().stream()
        .filter(institutionPoints ->
            !hasSameInstitutionPoints(currentCandidate, institutionPoints)
                || hasUpdatedCreators(
                    creatorsOrInstitutionsAreUpdated, request, currentCandidate, institutionPoints))
        .toList();
  }

  /**
   * Returns current approvals for all institutions that should have their approval deleted because
   * they no longer have associated points.
   */
  public static List<ApprovalStatusDao> getApprovalsToDelete(
      Candidate currentCandidate, Candidate updatedCandidate) {
    return currentCandidate.approvals().keySet().stream()
        .filter(not(id -> updatedCandidate.getInstitutionPoints(id).isPresent()))
        .map(id -> currentCandidate.approvals().get(id))
        .map(Approval::toDao)
        .toList();
  }

  public static List<ApprovalResetReason> findResetReasons(
      UpsertNviCandidateRequest request, Candidate candidate) {
    return Stream.of(ApprovalResetReason.values())
        .filter(reason -> isReasonToReset(reason, request, candidate))
        .toList();
  }

  private static boolean isReasonToReset(
      ApprovalResetReason reason, UpsertNviCandidateRequest request, Candidate candidate) {
    return switch (reason) {
      case PREVIOUSLY_NOT_APPLICABLE -> !candidate.isApplicable();
      case PUBLICATION_CHANNEL -> publicationChannelIsUpdated(request, candidate);
      case INSTANCE_TYPE -> instanceTypeIsUpdated(request, candidate);
      case CREATORS -> creatorsAreUpdatedForAnyInstitution(request, candidate);
      case PUBLICATION_YEAR -> publicationYearIsUpdated(request, candidate);
    };
  }

  private static boolean creatorsAreUpdatedForAnyInstitution(
      UpsertNviCandidateRequest request, Candidate candidate) {
    var institutionPoints =
        Stream.concat(
            candidate.getInstitutionPoints().stream(),
            request.pointCalculation().institutionPoints().stream());
    return creatorsOrInstitutionsAreUpdated(request, candidate)
        && institutionPoints
            .map(InstitutionPoints::institutionId)
            .anyMatch(
                institutionId -> !hasSameCreatorsForInstitution(request, candidate, institutionId));
  }

  private static boolean creatorsOrInstitutionsAreUpdated(
      UpsertNviCandidateRequest request, Candidate candidate) {
    return creatorsAreUpdated(request, candidate)
        || hasChangeInTopLevelOrganizations(request, candidate);
  }

  private static boolean hasUpdatedCreators(
      boolean creatorsOrInstitutionsAreUpdated,
      UpsertNviCandidateRequest request,
      Candidate candidate,
      InstitutionPoints institutionPoints) {
    return creatorsOrInstitutionsAreUpdated
        && !hasSameCreatorsForInstitution(request, candidate, institutionPoints.institutionId());
  }

  private static Set<URI> getInstitutionIds(Collection<InstitutionPoints> institutionPoints) {
    return institutionPoints.stream()
        .map(InstitutionPoints::institutionId)
        .collect(Collectors.toSet());
  }

  private static boolean hasSameCreatorsForInstitution(
      UpsertNviCandidateRequest request, Candidate candidate, URI institutionId) {
    var currentCreators = candidate.publicationDetails().nviCreators();
    return getCreatorKeysForInstitution(currentCreators, institutionId)
        .equals(getCreatorKeysForInstitution(request.nviCreators(), institutionId));
  }

  private static List<String> getCreatorKeysForInstitution(
      Collection<NviCreator> creators, URI institutionId) {
    return creators.stream()
        .filter(NviCreator.isAffiliatedWithTopLevelOrganization(institutionId))
        .map(Candidate::toCreatorKey)
        .sorted(Comparator.nullsFirst(Comparator.naturalOrder()))
        .toList();
  }

  private static String toCreatorKey(NviCreator creator) {
    return creator.isVerified() ? creator.id().toString() : creator.name();
  }

  private static boolean publicationChannelIsUpdated(
      UpsertNviCandidateRequest request, Candidate candidate) {
    var requestChannel = PublicationChannel.from(request.pointCalculation().channel());
    return channelDataIsUpdated(candidate.getPublicationChannel(), requestChannel);
  }

  private static boolean channelDataIsUpdated(
      PublicationChannel currentChannel, PublicationChannel requestChannel) {
    return isNull(currentChannel)
        || !Objects.equals(currentChannel.id(), requestChannel.id())
        || currentChannel.channelType() != requestChannel.channelType()
        || currentChannel.scientificValue() != requestChannel.scientificValue();
  }

  private static boolean publicationYearIsUpdated(
      UpsertNviCandidateRequest request, Candidate candidate) {
    var publicationYearOfCandidate = candidate.publicationDetails().publicationDate().year();
    var publicationYearFromRequest = request.publicationDetails().publicationDate().year();
    return not(publicationYearOfCandidate::equals).test(publicationYearFromRequest);
  }

  private static boolean hasChangeInTopLevelOrganizations(
      UpsertNviCandidateRequest request, Candidate candidate) {
    var oldTopLevelOrganizations = getInstitutionIds(candidate.getInstitutionPoints());
    var newTopLevelOrganizations =
        getInstitutionIds(request.pointCalculation().institutionPoints());
    return !oldTopLevelOrganizations.equals(newTopLevelOrganizations);
  }

  private static Boolean hasSameInstitutionPoints(
      Candidate candidate, InstitutionPoints institutionPoints) {
    return Optional.ofNullable(
            candidate.getPointValueForInstitution(institutionPoints.institutionId()))
        .map(currentPoints ->
            isEqualWithSameScale(currentPoints, institutionPoints.institutionPoints()))
        .orElse(false);
  }

  private static boolean isEqualWithSameScale(BigDecimal currentPoints, BigDecimal newPoints) {
    return Objects.equals(
        adjustScaleAndRoundingMode(currentPoints), adjustScaleAndRoundingMode(newPoints));
  }

  /*
   * Checks whether the set of creators is the same in the request and the candidate.
   * This allows for unverified creators to be converted to verified creators by assuming that
   * a removed creator is replaced by a new creator with the same affiliations.
   */
  private static boolean creatorsAreUpdated(
      UpsertNviCandidateRequest request, Candidate candidate) {
    var oldCreatorCount = candidate.publicationDetails().nviCreators().size();
    var newCreatorCount = request.nviCreators().size();
    var hasSameCount = oldCreatorCount == newCreatorCount;
    var hasSameCreators = hasSameCreators(request, candidate);
    return !(hasSameCount && hasSameCreators);
  }

  private static boolean hasSameCreators(UpsertNviCandidateRequest request, Candidate candidate) {
    var affiliationsOfRemovedUnverifiedCreators =
        candidate.publicationDetails().unverifiedCreators().stream()
            .filter(not(creator -> request.unverifiedCreators().contains(creator)))
            .map(NviCreator::nviAffiliations)
            .map(HashSet::new)
            .toList();

    var currentCreatorIds = candidate.getVerifiedNviCreatorIds();
    var affiliationsOfNewVerifiedCreators =
        request.verifiedCreators().stream()
            .filter(not(creator -> currentCreatorIds.contains(creator.id())))
            .map(NviCreator::nviAffiliations)
            .map(HashSet::new)
            .toList();

    var removedInNew =
        affiliationsOfNewVerifiedCreators.containsAll(affiliationsOfRemovedUnverifiedCreators);
    var newInRemoved =
        affiliationsOfRemovedUnverifiedCreators.containsAll(affiliationsOfNewVerifiedCreators);
    return removedInNew && newInRemoved;
  }

  private static boolean instanceTypeIsUpdated(
      UpsertNviCandidateRequest request, Candidate candidate) {
    var newType = request.pointCalculation().instanceType();
    var currentType = candidate.getPublicationType();
    return !Objects.equals(newType, currentType);
  }

  private static Map<UUID, Note> mapToNotesMap(Collection<NoteDao> notes) {
    return notes.stream()
        .map(Note::fromDao)
        .collect(Collectors.toMap(Note::noteIdentifier, Function.identity()));
  }

  private static Map<URI, Approval> mapToApprovalsMap(Collection<ApprovalStatusDao> approvals) {
    return approvals.stream()
        .map(Approval::fromDao)
        .collect(Collectors.toMap(Approval::institutionId, Function.identity()));
  }

  public List<Approval> createResetApprovalsForInstitutions(
      Collection<InstitutionPoints> institutionPoints) {
    var oldApprovals = approvals();
    var resetApprovals = new ArrayList<Approval>();
    for (var institutionPoint : institutionPoints) {
      var organizationId = institutionPoint.institutionId();
      var currentApproval = oldApprovals.get(organizationId);
      var newApproval =
          isNull(currentApproval)
              ? createNewApproval(identifier, organizationId)
              : currentApproval.resetApproval();
      resetApprovals.add(newApproval);
    }
    return resetApprovals;
  }

  private Set<URI> getVerifiedNviCreatorIds() {
    return publicationDetails.getVerifiedNviCreatorIds();
  }

  public Builder copy() {
    return new Builder()
        .withIdentifier(identifier())
        .withApplicable(applicable())
        .withApprovals(approvals())
        .withNotes(notes())
        .withPeriod(period())
        .withReportStatus(reportStatus())
        .withReportedDate(reportedDate())
        .withModifiedDate(modifiedDate())
        .withCreatedDate(createdDate())
        .withPointCalculation(pointCalculation())
        .withPublicationDetails(publicationDetails())
        .withRevision(revision())
        .withVersion(version());
  }

  /**
   * Creates a copy of the approval with the user assigned, if the approval exists and is currently
   * unassigned.
   *
   * @return Optional containing the updated approval, or empty if no update needed
   */
  private Optional<Approval> assignUserToApprovalIfUnassigned(String username, URI institutionId) {
    var approval = approvals.get(institutionId);
    if (isNull(approval) || approval.isAssigned()) {
      return Optional.empty();
    }
    var updatedApproval = approval.withAssignee(new UpdateAssigneeRequest(institutionId, username));
    return Optional.of(updatedApproval);
  }

  private boolean isDispute() {
    var approvalStatuses = streamApprovals().map(Approval::status).toList();
    return approvalStatuses.stream().anyMatch(APPROVED::equals)
        && approvalStatuses.stream().anyMatch(REJECTED::equals);
  }

  private boolean areAllApprovalsApproved() {
    return streamApprovals().map(Approval::status).allMatch(APPROVED::equals);
  }

  private boolean areAllApprovalsPending() {
    return streamApprovals().map(Approval::status).allMatch(PENDING::equals);
  }

  private boolean areAnyApprovalsPending() {
    return streamApprovals().map(Approval::status).anyMatch(PENDING::equals);
  }

  private Stream<Approval> streamApprovals() {
    return approvals.values().stream();
  }

  private void validateCandidateState() {
    if (isNull(period) || !period.isOpen()) {
      throw new IllegalStateException(PERIOD_NOT_OPENED_MESSAGE);
    }
    if (period.isClosed()) {
      throw new IllegalStateException(PERIOD_CLOSED_MESSAGE);
    }
  }

  public static final class Builder {

    private UUID identifier;
    private boolean applicable;
    private Map<URI, Approval> approvals;
    private Map<UUID, Note> notes;
    private NviPeriod period;
    private PointCalculation pointCalculation;
    private PublicationDetails publicationDetails;
    private Instant createdDate;
    private Instant modifiedDate;
    private ReportStatus reportStatus;
    private Instant reportedDate;
    private Long revision;
    private UUID version;

    private Builder() {}

    public Builder withIdentifier(UUID identifier) {
      this.identifier = identifier;
      return this;
    }

    public Builder withApplicable(boolean applicable) {
      this.applicable = applicable;
      return this;
    }

    public Builder withApprovals(Map<URI, Approval> approvals) {
      this.approvals = approvals;
      return this;
    }

    public Builder withNotes(Map<UUID, Note> notes) {
      this.notes = notes;
      return this;
    }

    public Builder withPeriod(NviPeriod period) {
      this.period = period;
      return this;
    }

    public Builder withPointCalculation(PointCalculation pointCalculation) {
      this.pointCalculation = pointCalculation;
      return this;
    }

    public Builder withPublicationDetails(PublicationDetails publicationDetails) {
      this.publicationDetails = publicationDetails;
      return this;
    }

    public Builder withCreatedDate(Instant createdDate) {
      this.createdDate = createdDate;
      return this;
    }

    public Builder withModifiedDate(Instant modifiedDate) {
      this.modifiedDate = modifiedDate;
      return this;
    }

    public Builder withReportStatus(ReportStatus reportStatus) {
      this.reportStatus = reportStatus;
      return this;
    }

    public Builder withReportedDate(Instant reportedDate) {
      this.reportedDate = reportedDate;
      return this;
    }

    public Builder withRevision(Long revision) {
      this.revision = revision;
      return this;
    }

    public Builder withVersion(UUID version) {
      this.version = version;
      return this;
    }

    public Candidate build() {
      return new Candidate(
          identifier,
          applicable,
          approvals,
          notes,
          period,
          pointCalculation,
          publicationDetails,
          createdDate,
          modifiedDate,
          reportStatus,
          reportedDate,
          revision,
          version);
    }
  }
}

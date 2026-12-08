package no.sikt.nva.nvi.common.service;

import static java.util.function.Predicate.not;

import java.net.URI;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import no.sikt.nva.nvi.common.db.ApprovalStatusDao;
import no.sikt.nva.nvi.common.model.NviCreator;
import no.sikt.nva.nvi.common.service.model.Approval;
import no.sikt.nva.nvi.common.service.model.ApprovalResetReason;
import no.sikt.nva.nvi.common.service.model.Candidate;
import no.sikt.nva.nvi.common.service.model.InstitutionPoints;
import nva.commons.core.paths.UriWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

final class ApprovalChangeLogger {

  private static final Logger LOGGER = LoggerFactory.getLogger(ApprovalChangeLogger.class);
  private static final String NO_PREVIOUS_APPROVAL = "NEW";

  private ApprovalChangeLogger() {}

  static void logApprovalChanges(
      Candidate candidate,
      Candidate updatedCandidate,
      Collection<ApprovalResetReason> resetReasons,
      Collection<InstitutionPoints> institutionsToReset,
      Collection<ApprovalStatusDao> approvalsToDelete) {
    var resetInstitutionIds =
        institutionsToReset.stream().map(InstitutionPoints::institutionId).toList();
    var keptInstitutionIds =
        updatedCandidate.getInstitutionPoints().stream()
            .map(InstitutionPoints::institutionId)
            .filter(not(resetInstitutionIds::contains))
            .toList();
    var removedInstitutionIds =
        approvalsToDelete.stream()
            .map(approval -> approval.approvalStatus().institutionId())
            .toList();
    var creators = getAffiliationsByCreator(candidate);
    var updatedCreators = getAffiliationsByCreator(updatedCandidate);
    LOGGER.info(
        "Approval changes for candidate {}: resetReasons={}, changes={}, creatorsAdded={},"
            + " creatorsRemoved={}, creatorsChanged={}, creatorShares={}->{}, reset={}, kept={},"
            + " removed={}",
        candidate.identifier(),
        resetReasons,
        describeChanges(candidate, updatedCandidate),
        describeCreatorsMissingFrom(creators, updatedCreators),
        describeCreatorsMissingFrom(updatedCreators, creators),
        describeCreatorsWithChangedAffiliations(creators, updatedCreators),
        candidate.getCreatorShareCount(),
        updatedCandidate.getCreatorShareCount(),
        describeInstitutions(candidate, updatedCandidate, resetInstitutionIds),
        describeInstitutions(candidate, updatedCandidate, keptInstitutionIds),
        describeInstitutions(candidate, updatedCandidate, removedInstitutionIds));
  }

  private static List<String> describeChanges(Candidate candidate, Candidate updatedCandidate) {
    return Stream.of(
            describeChange(
                "channel", describeChannel(candidate), describeChannel(updatedCandidate)),
            describeChange(
                "instanceType",
                candidate.getPublicationType(),
                updatedCandidate.getPublicationType()),
            describeChange("year", getYear(candidate), getYear(updatedCandidate)))
        .flatMap(Optional::stream)
        .toList();
  }

  private static Optional<String> describeChange(String name, Object before, Object after) {
    return Objects.equals(before, after)
        ? Optional.empty()
        : Optional.of("%s: %s -> %s".formatted(name, before, after));
  }

  private static String describeChannel(Candidate candidate) {
    return Optional.ofNullable(candidate.getPublicationChannel())
        .map(channel ->
            "%s (%s, %s)".formatted(channel.id(), channel.channelType(), channel.scientificValue()))
        .orElse(null);
  }

  private static String getYear(Candidate candidate) {
    return candidate.publicationDetails().publicationDate().year();
  }

  private static Map<String, String> getAffiliationsByCreator(Candidate candidate) {
    return candidate.publicationDetails().nviCreators().stream()
        .sorted(Comparator.comparing(ApprovalChangeLogger::describeAffiliations))
        .collect(
            Collectors.toMap(
                ApprovalChangeLogger::getCreatorKey,
                ApprovalChangeLogger::describeAffiliations,
                "%s %s"::formatted));
  }

  private static String getCreatorKey(NviCreator creator) {
    return creator.isVerified() ? getIdentifier(creator.id()) : String.valueOf(creator.name());
  }

  private static String describeAffiliations(NviCreator creator) {
    return creator.nviAffiliations().stream()
        .map(ApprovalChangeLogger::getIdentifier)
        .sorted()
        .collect(Collectors.joining(", ", "(", ")"));
  }

  private static List<String> describeCreatorsMissingFrom(
      Map<String, String> creators, Map<String, String> otherCreators) {
    return otherCreators.entrySet().stream()
        .filter(creator -> !creators.containsKey(creator.getKey()))
        .map(creator -> "%s %s".formatted(creator.getKey(), creator.getValue()))
        .toList();
  }

  private static List<String> describeCreatorsWithChangedAffiliations(
      Map<String, String> creators, Map<String, String> updatedCreators) {
    return creators.entrySet().stream()
        .filter(creator -> updatedCreators.containsKey(creator.getKey()))
        .filter(creator -> !creator.getValue().equals(updatedCreators.get(creator.getKey())))
        .map(creator ->
            "%s: %s -> %s"
                .formatted(
                    creator.getKey(), creator.getValue(), updatedCreators.get(creator.getKey())))
        .toList();
  }

  private static String getIdentifier(URI uri) {
    return UriWrapper.fromUri(uri).getLastPathElement();
  }

  private static List<String> describeInstitutions(
      Candidate candidate, Candidate updatedCandidate, Collection<URI> institutionIds) {
    return institutionIds.stream()
        .map(institutionId -> describeInstitution(candidate, updatedCandidate, institutionId))
        .toList();
  }

  private static String describeInstitution(
      Candidate candidate, Candidate updatedCandidate, URI institutionId) {
    var previousStatus =
        Optional.ofNullable(candidate.approvals().get(institutionId))
            .map(Approval::status)
            .map(Enum::name)
            .orElse(NO_PREVIOUS_APPROVAL);
    return "%s: %s, points %s -> %s"
        .formatted(
            getIdentifier(institutionId),
            previousStatus,
            candidate.getPointValueForInstitution(institutionId),
            updatedCandidate.getPointValueForInstitution(institutionId));
  }
}

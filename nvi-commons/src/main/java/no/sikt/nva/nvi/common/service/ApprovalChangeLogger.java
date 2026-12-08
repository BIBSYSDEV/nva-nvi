package no.sikt.nva.nvi.common.service;

import static java.util.function.Predicate.not;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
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
      Collection<InstitutionPoints> institutionsToReset) {
    var resetInstitutionIds =
        institutionsToReset.stream().map(InstitutionPoints::institutionId).toList();
    var keptInstitutionIds =
        updatedCandidate.getInstitutionPoints().stream()
            .map(InstitutionPoints::institutionId)
            .filter(not(resetInstitutionIds::contains))
            .toList();
    var removedInstitutionIds =
        candidate.approvals().keySet().stream()
            .filter(not(id -> updatedCandidate.getInstitutionPoints(id).isPresent()))
            .toList();
    LOGGER.info(
        "Approval changes for candidate {}: resetReasons={}, changes={}, creatorShares={}->{},"
            + " reset={}, kept={}, removed={}",
        candidate.identifier(),
        resetReasons,
        describeChanges(candidate, updatedCandidate),
        candidate.getCreatorShareCount(),
        updatedCandidate.getCreatorShareCount(),
        describeInstitutions(candidate, updatedCandidate, resetInstitutionIds),
        describeInstitutions(candidate, updatedCandidate, keptInstitutionIds),
        describeInstitutions(candidate, updatedCandidate, removedInstitutionIds));
  }

  private static List<String> describeChanges(Candidate candidate, Candidate updatedCandidate) {
    var creators = describeCreators(candidate);
    var updatedCreators = describeCreators(updatedCandidate);
    return Stream.of(
            describeChange(
                "channel", describeChannel(candidate), describeChannel(updatedCandidate)),
            describeChange(
                "instanceType",
                candidate.getPublicationType(),
                updatedCandidate.getPublicationType()),
            describeChange("year", getYear(candidate), getYear(updatedCandidate)),
            describeChange(
                "creators removed -> added",
                difference(creators, updatedCreators),
                difference(updatedCreators, creators)))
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

  private static List<String> describeCreators(Candidate candidate) {
    return candidate.publicationDetails().nviCreators().stream()
        .map(ApprovalChangeLogger::describeCreator)
        .toList();
  }

  private static String describeCreator(NviCreator creator) {
    var creatorKey = creator.isVerified() ? getIdentifier(creator.id()) : creator.name();
    var affiliations =
        creator.nviAffiliations().stream()
            .map(ApprovalChangeLogger::getIdentifier)
            .sorted()
            .toList();
    return "%s %s".formatted(creatorKey, affiliations);
  }

  private static List<String> difference(Collection<String> values, Collection<String> others) {
    return values.stream().filter(not(others::contains)).toList();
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

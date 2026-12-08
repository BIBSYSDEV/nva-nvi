package no.sikt.nva.nvi.common.service;

import static java.util.function.Predicate.not;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import no.sikt.nva.nvi.common.db.ApprovalStatusDao;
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
    LOGGER.info(
        "Approval changes for candidate {}: resetReasons={}, creatorShares={}->{}, reset={},"
            + " kept={}, removed={}",
        candidate.identifier(),
        resetReasons,
        candidate.getCreatorShareCount(),
        updatedCandidate.getCreatorShareCount(),
        describeInstitutions(candidate, updatedCandidate, resetInstitutionIds),
        describeInstitutions(candidate, updatedCandidate, keptInstitutionIds),
        describeInstitutions(candidate, updatedCandidate, removedInstitutionIds));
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
            UriWrapper.fromUri(institutionId).getLastPathElement(),
            previousStatus,
            candidate.getPointValueForInstitution(institutionId),
            updatedCandidate.getPointValueForInstitution(institutionId));
  }
}

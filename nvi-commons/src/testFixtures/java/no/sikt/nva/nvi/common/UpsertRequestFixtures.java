package no.sikt.nva.nvi.common;

import static java.util.Collections.emptyList;
import static no.sikt.nva.nvi.common.UpsertRequestBuilder.randomUpsertRequestBuilder;
import static no.sikt.nva.nvi.common.dto.PointCalculationDtoBuilder.randomPointCalculationDtoBuilder;
import static no.sikt.nva.nvi.common.model.NviCreatorFixtures.verifiedNviCreatorFrom;
import static no.sikt.nva.nvi.common.model.OrganizationFixtures.createOrganizationWithSubUnit;
import static no.unit.nva.testutils.RandomDataGenerator.randomString;
import static no.unit.nva.testutils.RandomDataGenerator.randomUri;

import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import no.sikt.nva.nvi.common.client.model.Organization;
import no.sikt.nva.nvi.common.dto.UpsertNonNviCandidateRequest;
import no.sikt.nva.nvi.common.dto.UpsertNviCandidateRequest;
import no.sikt.nva.nvi.common.model.NviCreator;
import no.sikt.nva.nvi.common.model.UpdateStatusRequest;
import no.sikt.nva.nvi.common.model.UserInstance;
import no.sikt.nva.nvi.common.service.model.ApprovalStatus;

public final class UpsertRequestFixtures {

  private UpsertRequestFixtures() {}

  public static UpsertNonNviCandidateRequest createUpsertNonCandidateRequest(URI publicationId) {
    return new UpsertNonNviCandidateRequest(publicationId, Instant.now());
  }

  public static UpdateStatusRequest createUpdateStatusRequest(
      ApprovalStatus status, URI institutionId, String username) {
    return UpdateStatusRequest.builder()
        .withReason(status == ApprovalStatus.REJECTED ? randomString() : null)
        .withApprovalStatus(status)
        .withInstitutionId(institutionId)
        .withUsername(username)
        .build();
  }

  public static UpdateStatusRequest createUpdateStatusRequest(
      ApprovalStatus status, UserInstance userInstance) {
    return UpdateStatusRequest.builder()
        .withReason(status == ApprovalStatus.REJECTED ? randomString() : null)
        .withApprovalStatus(status)
        .withInstitutionId(userInstance.topLevelOrganizationId())
        .withUsername(userInstance.userName().toString())
        .build();
  }

  public static UpsertRequestBuilder createUpsertCandidateRequest(
      Collection<Organization> topLevelOrganizations) {
    var creators = new ArrayList<NviCreator>();
    var pointCalculation = randomPointCalculationDtoBuilder().withInstitutionPoints(emptyList());

    for (var organization : topLevelOrganizations) {
      var creator = verifiedNviCreatorFrom(organization);
      creators.add(creator);
      pointCalculation =
          pointCalculation.withAdditionalPointFor(organization.id(), randomUri(), creator.id());
    }

    return randomUpsertRequestBuilder()
        .withPointCalculation(pointCalculation.build())
        .withNviCreators(creators)
        .withTopLevelOrganizations(topLevelOrganizations);
  }

  public static UpsertRequestBuilder createUpsertCandidateRequest(Organization... organizations) {
    var topLevelOrganizations = List.of(organizations);
    return createUpsertCandidateRequest(topLevelOrganizations);
  }

  public static UpsertRequestBuilder createUpsertCandidateRequest(URI... organizations) {
    var topLevelOrganizations =
        Stream.of(organizations)
            .map(Organization.builder()::withId)
            .map(Organization.Builder::build)
            .toList();
    return createUpsertCandidateRequest(topLevelOrganizations);
  }

  public static UpsertNviCandidateRequest createUpsertCandidateRequestWithSingleAffiliation(
      URI topLevelOrg, URI affiliation) {
    var topLevelOrganization = createOrganizationWithSubUnit(topLevelOrg, affiliation);
    var creators = List.of(verifiedNviCreatorFrom(topLevelOrganization, affiliation));
    return randomUpsertRequestBuilder()
        .withCreatorsAndPoints(Map.of(topLevelOrganization, creators))
        .build();
  }
}

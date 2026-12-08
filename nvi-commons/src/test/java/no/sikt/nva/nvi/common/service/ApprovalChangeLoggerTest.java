package no.sikt.nva.nvi.common.service;

import static no.sikt.nva.nvi.common.db.PeriodRepositoryFixtures.setupOpenPeriod;
import static no.sikt.nva.nvi.common.model.CandidateFixtures.randomApplicableCandidateRequestBuilder;
import static no.sikt.nva.nvi.common.model.NviCreatorFixtures.unverifiedNviCreatorFrom;
import static no.sikt.nva.nvi.common.model.NviCreatorFixtures.verifiedNviCreatorFrom;
import static no.sikt.nva.nvi.common.model.OrganizationFixtures.randomTopLevelOrganization;
import static no.sikt.nva.nvi.common.model.PublicationDateFixtures.randomPublicationDateDtoInYear;
import static no.sikt.nva.nvi.test.TestUtils.CURRENT_YEAR;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import no.sikt.nva.nvi.common.client.model.Organization;
import no.sikt.nva.nvi.common.dto.PublicationChannelDto;
import no.sikt.nva.nvi.common.model.ChannelType;
import no.sikt.nva.nvi.common.model.NviCreator;
import no.sikt.nva.nvi.common.model.ScientificValue;
import nva.commons.logutils.LogRecorder;
import org.junit.jupiter.api.Test;

class ApprovalChangeLoggerTest extends CandidateTestSetup {

  private static final URI CHANNEL_ID =
      URI.create("https://example.org/publication-channels-v2/journal/123/2018");
  private static final URI UPDATED_CHANNEL_ID =
      URI.create("https://example.org/publication-channels-v2/journal/456/2018");

  @Test
  void shouldLogChangedChannelAndYearWhenApprovalsAreReset() {
    var organization = randomTopLevelOrganization();
    Map<Organization, Collection<NviCreator>> creators =
        Map.of(organization, List.of(verifiedNviCreatorFrom(organization)));
    var nextYear = CURRENT_YEAR + 1;
    setupOpenPeriod(scenario, nextYear);
    var requestBuilder =
        randomApplicableCandidateRequestBuilder(creators)
            .withPublicationDate(randomPublicationDateDtoInYear(CURRENT_YEAR))
            .withPublicationChannel(journalWithId(CHANNEL_ID));
    scenario.upsertCandidate(requestBuilder.build());
    var logRecorder = LogRecorder.forClass(ApprovalChangeLogger.class);

    var updatedRequest =
        requestBuilder
            .withPublicationDate(randomPublicationDateDtoInYear(nextYear))
            .withPublicationChannel(journalWithId(UPDATED_CHANNEL_ID))
            .build();
    scenario.upsertCandidate(updatedRequest);

    var expectedChannelChange =
        "channel: %s -> %s"
            .formatted(describeJournal(CHANNEL_ID), describeJournal(UPDATED_CHANNEL_ID));
    assertThat(logRecorder.asString())
        .contains("resetReasons=[PUBLICATION_CHANNEL, PUBLICATION_YEAR]")
        .contains(expectedChannelChange)
        .contains("year: %s -> %s".formatted(CURRENT_YEAR, nextYear));
  }

  @Test
  void shouldNotLogChangedCreatorsWhenUnverifiedCreatorsWithSameNameAreReordered() {
    var organization = randomTopLevelOrganization();
    var verifiedCreator = verifiedNviCreatorFrom(organization);
    var firstCreator = unverifiedNviCreatorFrom(organization, organization.hasPart().get(0).id());
    var secondCreator =
        firstCreator
            .copy()
            .withNviAffiliations(List.of(organization.hasPart().get(1).id()))
            .build();
    var requestBuilder =
        randomApplicableCandidateRequestBuilder(
            Map.of(organization, List.of(verifiedCreator, firstCreator, secondCreator)));
    scenario.upsertCandidate(requestBuilder.build());
    var logRecorder = LogRecorder.forClass(ApprovalChangeLogger.class);

    var reorderedRequest =
        requestBuilder.withNviCreators(verifiedCreator, secondCreator, firstCreator).build();
    scenario.upsertCandidate(reorderedRequest);

    assertThat(logRecorder.asString())
        .contains("creatorsAdded=[], creatorsRemoved=[], creatorsChanged=[]");
  }

  private static PublicationChannelDto journalWithId(URI channelId) {
    return PublicationChannelDto.builder()
        .withId(channelId)
        .withChannelType(ChannelType.JOURNAL)
        .withScientificValue(ScientificValue.LEVEL_ONE)
        .build();
  }

  private static String describeJournal(URI channelId) {
    return "%s (%s, %s)".formatted(channelId, ChannelType.JOURNAL, ScientificValue.LEVEL_ONE);
  }
}

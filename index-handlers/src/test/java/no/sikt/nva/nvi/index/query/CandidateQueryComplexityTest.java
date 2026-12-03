package no.sikt.nva.nvi.index.query;

import static java.util.Collections.emptyList;
import static no.sikt.nva.nvi.index.query.QueryFilterType.COLLABORATION;
import static no.sikt.nva.nvi.index.query.QueryFilterType.OTHERS_APPROVE;
import static no.sikt.nva.nvi.index.query.QueryFilterType.OTHERS_REJECT;
import static no.sikt.nva.nvi.index.utils.SearchConstants.constructQuery;
import static no.sikt.nva.nvi.test.TestConstants.THIS_YEAR;
import static org.assertj.core.api.SoftAssertions.assertSoftly;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

import java.net.URI;
import java.util.List;
import java.util.stream.Stream;
import no.sikt.nva.nvi.index.model.search.CandidateSearchParameters;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class CandidateQueryComplexityTest {

  private static final int MAX_NESTED_QUERIES = 3;
  private static final int MAX_DEPTH = 7;
  private static final URI TOP_LEVEL_ORGANIZATION =
      URI.create("https://api.dev.nva.aws.unit.no/cristin/organization/194.0.0.0");
  private static final List<String> AFFILIATION_IDENTIFIERS =
      List.of("194.0.0.0", "194.63.0.0", "194.64.0.0", "194.65.0.0", "194.66.0.0");
  private static final String USERNAME = "curator@194";

  @ParameterizedTest
  @MethodSource("candidateSearchParameters")
  void shouldKeepQueryComplexityWithinLimits(CandidateSearchParameters searchParameters) {
    var query = constructQuery(searchParameters);

    var queryShape = QueryShape.of(query);

    var queryJson = query.toJsonString();
    assertSoftly(softly -> {
      softly
          .assertThat(queryShape.nestedQueries())
          .as("Nested queries in %s", queryJson)
          .isLessThanOrEqualTo(MAX_NESTED_QUERIES);
      softly
          .assertThat(queryShape.depth())
          .as("Depth of %s", queryJson)
          .isLessThanOrEqualTo(MAX_DEPTH);
    });
  }

  private static Stream<Arguments> candidateSearchParameters() {
    return Stream.of(
        argumentSet("Default parameters", candidateSearch().build()),
        argumentSet("NVI admin", candidateSearch().withAffiliations(emptyList()).build()),
        argumentSet("All query parameters", candidateSearchWithAllQueryParameters().build()),
        argumentSet(
            "All query parameters and filter=collaboration",
            candidateSearchWithAllQueryParameters().withFilter(COLLABORATION.getValue()).build()),
        argumentSet(
            "All query parameters and filter=approvedByOthers",
            candidateSearchWithAllQueryParameters().withFilter(OTHERS_APPROVE.getValue()).build()),
        argumentSet(
            "All query parameters and filter=rejectedByOthers",
            candidateSearchWithAllQueryParameters().withFilter(OTHERS_REJECT.getValue()).build()));
  }

  /** Mirrors the defaults set by {@code CandidateSearchParameters.fromRequestInfo}. */
  private static CandidateSearchParameters.Builder candidateSearch() {
    return CandidateSearchParameters.builder()
        .withAffiliations(List.of(AFFILIATION_IDENTIFIERS.getFirst()))
        .withFilter("")
        .withUsername(USERNAME)
        .withYear(THIS_YEAR)
        .withTopLevelCristinOrg(TOP_LEVEL_ORGANIZATION);
  }

  private static CandidateSearchParameters.Builder candidateSearchWithAllQueryParameters() {
    return candidateSearch()
        .withAffiliations(AFFILIATION_IDENTIFIERS)
        .withSearchTerm("some search term")
        .withTitle("Some title")
        .withCategory("AcademicArticle")
        .withAssignee(USERNAME)
        .withExcludeUnassigned(true)
        .withStatuses(List.of("new", "pending"))
        .withGlobalStatuses(List.of("pending", "dispute"));
  }
}

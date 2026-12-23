package no.sikt.nva.nvi.index.query;

import static no.sikt.nva.nvi.index.utils.QueryFunctions.existsQuery;
import static no.sikt.nva.nvi.index.utils.QueryFunctions.fieldValueQuery;
import static no.sikt.nva.nvi.index.utils.QueryFunctions.mustMatch;
import static no.sikt.nva.nvi.index.utils.QueryFunctions.mustNotMatch;
import static no.sikt.nva.nvi.index.utils.QueryFunctions.nestedQuery;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.opensearch.client.opensearch._types.query_dsl.QueryBuilders;

class QueryShapeTest {

  @Test
  void shouldCountNestedQueriesAndDepth() {
    var query =
        mustMatch(
            nestedQuery("approvals", fieldValueQuery("approvals.institutionId", "someInstitution")),
            mustNotMatch(existsQuery("approvals.assignee")),
            fieldValueQuery("year", "2026"));

    assertThat(QueryShape.of(query)).isEqualTo(new QueryShape(1, 3));
  }

  @Test
  void shouldRejectUnclassifiedQueryKind() {
    var constantScoreQuery =
        QueryBuilders.constantScore().filter(fieldValueQuery("year", "2026")).build().toQuery();

    assertThatThrownBy(() -> QueryShape.of(constantScoreQuery))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("ConstantScore");
  }
}

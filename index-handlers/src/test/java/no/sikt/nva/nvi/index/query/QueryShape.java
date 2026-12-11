package no.sikt.nva.nvi.index.query;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.opensearch.client.opensearch._types.query_dsl.BoolQuery;
import org.opensearch.client.opensearch._types.query_dsl.NestedQuery;
import org.opensearch.client.opensearch._types.query_dsl.Query;

/**
 * Structural measures of an OpenSearch query tree. Nested queries are block joins and the main cost
 * driver. Depth shows how convoluted the generated query is.
 */
record QueryShape(int nestedQueries, int depth) {

  private static final QueryShape LEAF = new QueryShape(0, 1);
  private static final Set<Query.Kind> LEAF_KINDS =
      EnumSet.of(
          Query.Kind.Exists,
          Query.Kind.MatchAll,
          Query.Kind.MatchPhrase,
          Query.Kind.MultiMatch,
          Query.Kind.Range,
          Query.Kind.Term,
          Query.Kind.Terms);

  static QueryShape of(Query query) {
    if (query.isBool()) {
      return ofBool(query.bool());
    }
    if (query.isNested()) {
      return ofNested(query.nested());
    }
    if (LEAF_KINDS.contains(query._kind())) {
      return LEAF;
    }
    throw new IllegalArgumentException(
        "Classify query kind " + query._kind() + " as a leaf or compound query");
  }

  private static QueryShape ofBool(BoolQuery boolQuery) {
    var clauseShapes =
        Stream.of(boolQuery.must(), boolQuery.should(), boolQuery.filter(), boolQuery.mustNot())
            .flatMap(List::stream)
            .map(QueryShape::of)
            .toList();
    return new QueryShape(
        clauseShapes.stream().mapToInt(QueryShape::nestedQueries).sum(),
        1 + clauseShapes.stream().mapToInt(QueryShape::depth).max().orElse(0));
  }

  private static QueryShape ofNested(NestedQuery nestedQuery) {
    var innerShape = of(nestedQuery.query());
    return new QueryShape(innerShape.nestedQueries() + 1, innerShape.depth() + 1);
  }
}

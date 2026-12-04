
package com.springboot.service;

import com.springboot.nutrition.NutritionEngine;
import com.springboot.nutrition.NutritionEngine.Item;
import com.springboot.nutrition.NutritionEngine.Result;
import com.springboot.repository.RecipeRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class RecipeNutritionService {

    static final String WATER_CODE = "WATER";

    private final JdbcTemplate jdbc;

    public record IngredientLine(
            String rawText,
            String name,
            Double grams,
            String gramsSource,
            String foodCode,
            String foodName,
            String matchGrade,
            String foodGroup
    ) {}

    public record RecipeNutrition(
            Long recipeId,
            String recipeName,
            List<IngredientLine> ingredients,
            Result result
    ) {}

    private record IngredientWithRecipe(
            Long recipeId,
            IngredientLine ingredient
    ) {}

    /**
     * 단일 레시피 영양 계산.
     * 기존 상세 페이지 기능을 위해 유지한다.
     */
    public Optional<RecipeNutrition> calculate(Long recipeId) {

        List<String> name = jdbc.queryForList(
                "SELECT name FROM recipes WHERE id = ?",
                String.class,
                recipeId
        );

        if (name.isEmpty()) {
            return Optional.empty();
        }

        List<IngredientLine> lines = jdbc.query("""
                SELECT ri.raw_text, ri.name, ri.grams, ri.grams_source,
                       f.code, f.name AS food_name, ri.match_grade, f.group_name
                FROM recipe_ingredients ri
                LEFT JOIN foods f ON f.id = ri.food_id
                WHERE ri.recipe_id = ?
                  AND ri.parse_status <> 'NON_FOOD'
                ORDER BY ri.position
                """,
                new RowMapper<IngredientLine>() {
                    @Override
                    public IngredientLine mapRow(ResultSet rs, int rowNum) throws SQLException {
                        String matchGrade = rs.getString(7);

                        IngredientLine ingredient = new IngredientLine(
                                rs.getString(1),
                                rs.getString(2),
                                (Double) rs.getObject(3),
                                rs.getString(4),
                                "UNMATCHED".equals(matchGrade) ? null : rs.getString(5),
                                rs.getString(6),
                                matchGrade,
                                rs.getString(8)
                        );

                        return ingredient;
                    }
                },
                recipeId
        );

        List<Item> items = lines.stream()
                .map(l -> new Item(l.rawText(), l.foodCode(), l.grams()))
                .toList();

        Result result = NutritionEngine.calculate(
                items,
                NutritionEngine.KEY_NUTRIENTS,
                per100g(lines)
        );

        return Optional.of(
                new RecipeNutrition(recipeId, name.getFirst(), lines, result)
        );
    }

    /**
     * 여러 레시피의 영양 정보를 한 번에 계산한다.
     *
     * DB 조회:
     * 1. 레시피 이름 조회
     * 2. 전체 레시피 재료 조회
     * 3. 전체 재료의 식품 영양성분 조회
     *
     * 계산 자체는 레시피별로 수행한다.
     */
    public Map<Long, RecipeNutrition> calculateMany(Collection<Long> recipeIds) {

        if (recipeIds == null || recipeIds.isEmpty()) {
            return Map.of();
        }

        List<Long> ids = recipeIds.stream()
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        if (ids.isEmpty()) {
            return Map.of();
        }

        String placeholders = String.join(
                ",",
                Collections.nCopies(ids.size(), "?")
        );

        // 1. 레시피 이름 조회
        Map<Long, String> names = new LinkedHashMap<>();

        jdbc.query(
                "SELECT id, name FROM recipes WHERE id IN (" + placeholders + ")",
                rs -> {
                    names.put(rs.getLong("id"), rs.getString("name"));
                },
                ids.toArray()
        );

        if (names.isEmpty()) {
            return Map.of();
        }

        // 2. 레시피별 재료 목록 조회
        List<IngredientWithRecipe> rows = jdbc.query("""
                SELECT ri.recipe_id,
                       ri.raw_text,
                       ri.name,
                       ri.grams,
                       ri.grams_source,
                       f.code,
                       f.name AS food_name,
                       ri.match_grade,
                       f.group_name
                FROM recipe_ingredients ri
                LEFT JOIN foods f ON f.id = ri.food_id
                WHERE ri.recipe_id IN (%s)
                  AND ri.parse_status <> 'NON_FOOD'
                ORDER BY ri.recipe_id, ri.position
                """.formatted(placeholders),
                new RowMapper<IngredientWithRecipe>() {
                    @Override
                    public IngredientWithRecipe mapRow(ResultSet rs, int rowNum) throws SQLException {
                        String matchGrade = rs.getString(8);

                        IngredientLine ingredient = new IngredientLine(
                                rs.getString(2),
                                rs.getString(3),
                                (Double) rs.getObject(4),
                                rs.getString(5),
                                "UNMATCHED".equals(matchGrade) ? null : rs.getString(6),
                                rs.getString(7),
                                matchGrade,
                                rs.getString(9)
                        );

                        return new IngredientWithRecipe(rs.getLong(1), ingredient);
                    }
                },
                ids.toArray()
        );

        // 레시피 ID별 재료 그룹
        Map<Long, List<IngredientLine>> grouped = new LinkedHashMap<>();

        names.keySet().forEach(id -> grouped.put(id, new ArrayList<>()));

        for (IngredientWithRecipe row : rows) {
            grouped.computeIfAbsent(
                    row.recipeId(),
                    id -> new ArrayList<>()
            ).add(row.ingredient());
        }

        // 모든 레시피의 재료를 합쳐 식품 영양성분을 한 번에 조회
        List<IngredientLine> allLines = rows.stream()
                .map(IngredientWithRecipe::ingredient)
                .toList();

        NutritionEngine.NutrientSource source = per100g(allLines);

        // 레시피별 계산
        Map<Long, RecipeNutrition> results = new LinkedHashMap<>();

        for (Map.Entry<Long, String> entry : names.entrySet()) {

            Long recipeId = entry.getKey();

            List<IngredientLine> lines = grouped.getOrDefault(
                    recipeId,
                    List.of()
            );

            // 재료가 없으면 계산 결과를 만들지 않는다.
            if (lines.isEmpty()) {
                continue;
            }

            List<Item> items = lines.stream()
                    .map(l -> new Item(
                            l.rawText(),
                            l.foodCode(),
                            l.grams()
                    ))
                    .toList();

            Result result = NutritionEngine.calculate(
                    items,
                    NutritionEngine.KEY_NUTRIENTS,
                    source
            );

            results.put(
                    recipeId,
                    new RecipeNutrition(
                            recipeId,
                            entry.getValue(),
                            lines,
                            result
                    )
            );
        }

        return Collections.unmodifiableMap(results);
    }

    NutritionEngine.NutrientSource per100g(List<IngredientLine> lines) {
        return per100gOf(
                lines.stream()
                        .map(IngredientLine::foodCode)
                        .filter(Objects::nonNull)
                        .toList()
        );
    }

    /**
     * 필요한 식품의 주요 영양소만 한 번에 읽는다.
     * 물은 영양소 값을 0으로 처리한다.
     */
    NutritionEngine.NutrientSource per100gOf(Collection<String> foodCodes) {

        Set<String> codes = new HashSet<>(foodCodes);
        codes.remove(WATER_CODE);

        Map<String, Map<String, Double>> values = new HashMap<>();

        if (!codes.isEmpty()) {

            String in = String.join(
                    ",",
                    Collections.nCopies(codes.size(), "?")
            );

            String nIn = String.join(
                    ",",
                    Collections.nCopies(
                            NutritionEngine.KEY_NUTRIENTS.size(),
                            "?"
                    )
            );

            List<Object> params = new ArrayList<>(codes);
            params.addAll(NutritionEngine.KEY_NUTRIENTS);

            jdbc.query(
                    "SELECT f.code, fn.nutrient_code, fn.content " +
                    "FROM food_nutrients fn " +
                    "JOIN foods f ON f.id = fn.food_id " +
                    "WHERE f.code IN (" + in + ") " +
                    "AND fn.nutrient_code IN (" + nIn + ")",
                    rs -> {
                        values.computeIfAbsent(
                                rs.getString(1),
                                k -> new HashMap<>()
                        ).put(
                                rs.getString(2),
                                (Double) rs.getObject(3)
                        );
                    },
                    params.toArray()
            );
        }

        Map<String, Double> water = new HashMap<>();

        NutritionEngine.KEY_NUTRIENTS.forEach(
                k -> water.put(k, 0.0)
        );

        values.put(WATER_CODE, water);

        return values::get;
    }
}

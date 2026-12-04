
package com.springboot.service;
import com.springboot.nutrition.NutritionEngine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.springboot.domain.Recipe;
import com.springboot.repository.RecipeRepository;

import lombok.RequiredArgsConstructor;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class HomeRecipeRecommendationService {

    private static final int RESULT_SIZE = 4;
    private static final int CANDIDATE_SIZE = 300;

    private static final String ENERGY = "에너지";
    private static final String SODIUM = "나트륨";
    private static final String PROTEIN = "단백질";
    private static final String SUGAR = "당류";
    private static final String SATURATED_FAT = "총 포화 지방산";
    private static final String FIBER = "총 식이섬유";

    private final RecipeRepository recipeRepository;
    private final RecipeNutritionService nutritionService;
    private final PersonalGoalService goalService;

    public RecommendationResult recommend(String username) {
        return recommend(username, RESULT_SIZE);
    }

    public RecommendationResult recommendAll(String username) {
        return recommend(username, Integer.MAX_VALUE);
    }

    private RecommendationResult recommend(String username, int resultSize) {

        boolean personalized = username != null && !username.isBlank();

        PersonalGoalService.Personal personal = null;

        if (personalized) {
            try {
                personal = goalService.personal(username);

                System.out.println("========== 추천 레시피 디버깅 ==========");
                System.out.println("로그인 사용자: " + username);
                System.out.println("조회된 영양 목표 개수: " + personal.goals().size());
                System.out.println("조회된 영양 목표: " + personal.goals());

            } catch (Exception e) {
                System.out.println("영양 목표 조회 실패!");
                e.printStackTrace();

                personalized = false;
            }
        }

        List<Recipe> recipes = recipeRepository
                .findByOwnerIsNull(PageRequest.of(0, CANDIDATE_SIZE))
                .getContent();

        if (recipes.isEmpty()) {
            return new RecommendationResult(
                    List.of(),
                    personalized,
                    personalized
                            ? "내 영양 목표에 맞춘 추천 레시피"
                            : "오늘의 추천 레시피",
                    "현재 추천할 수 있는 레시피가 없습니다."
            );
        }

        List<Long> recipeIds = recipes.stream()
                .map(Recipe::getId)
                .toList();

        Map<Long, RecipeNutritionService.RecipeNutrition> nutritionMap =
                nutritionService.calculateMany(recipeIds);

        List<Candidate> candidates = new ArrayList<>();

        for (Recipe recipe : recipes) {

            RecipeNutritionService.RecipeNutrition nutrition =
                    nutritionMap.get(recipe.getId());

            if (nutrition == null || nutrition.result() == null) {
                continue;
            }

            Map<String, Double> nutrients = new HashMap<>();

            for (String nutrient : List.of(
                    ENERGY, SODIUM, PROTEIN,
                    SUGAR, SATURATED_FAT, FIBER)) {

                if (nutrition.result().coverage(nutrient)
                        == NutritionEngine.CoverageLevel.COMPLETE) {

                    Double value = nutrition.result().totals().get(nutrient);

                    if (value != null && Double.isFinite(value) && value >= 0) {
                        nutrients.put(nutrient, value);
                    }
                }
            }

            if (!nutrients.isEmpty()) {
                candidates.add(new Candidate(recipe, nutrients));
            }
        }

        if (candidates.isEmpty()) {
            return new RecommendationResult(
                    List.of(),
                    personalized,
                    personalized
                            ? "내 영양 목표에 맞춘 추천 레시피"
                            : "오늘의 추천 레시피",
                    "영양 정보가 충분한 레시피를 찾지 못했습니다."
            );
        }

        List<RankedRecipe> ranked;

        if (personalized && personal != null && !personal.goals().isEmpty()) {
            ranked = rankByPersonalGoals(candidates, personal);
        } else {
            ranked = rankGenerally(candidates);
        }
        System.out.println("추천 방식: "
                + (personalized && personal != null && !personal.goals().isEmpty()
                ? "개인 영양 목표 기반 추천"
                : "일반 영양 균형 추천"));

        List<HomeRecipeCard> result = ranked.stream()
                .limit(resultSize)
                .map(RankedRecipe::card)
                .toList();

        return new RecommendationResult(
                result,
                personalized && personal != null && !personal.goals().isEmpty(),
                personalized && personal != null && !personal.goals().isEmpty()
                        ? "내 영양 목표에 맞춘 추천 레시피"
                        : "오늘의 추천 레시피",
                personalized && personal != null && !personal.goals().isEmpty()
                        ? "설정한 영양 목표와 우선순위를 고려한 레시피입니다."
                        : "영양 균형을 고려해 오늘의 레시피를 추천합니다."
        );
    }

    private List<RankedRecipe> rankByPersonalGoals(
            List<Candidate> candidates,
            PersonalGoalService.Personal personal) {

        List<PersonalGoalService.Goal> goals = personal.goals();

        List<Candidate> candidatesForRanking = candidates;

        // 가장 우선순위가 높은 목표 영양소의 데이터가 있는 레시피를 우선 사용
        if (!goals.isEmpty()) {

            String primaryNutrient = goals.get(0).nutrient();

            List<Candidate> primaryCandidates = candidates.stream()
                    .filter(candidate ->
                            candidate.nutrients().containsKey(primaryNutrient))
                    .toList();

            if (!primaryCandidates.isEmpty()) {
                candidatesForRanking = primaryCandidates;
            }
        }

        List<RankedRecipe> ranked = new ArrayList<>();

        for (Candidate candidate : candidatesForRanking) {

            double totalScore = 0;
            double totalWeight = 0;

            String reason = "영양 목표를 고려한 추천";

            for (int i = 0; i < goals.size(); i++) {

                PersonalGoalService.Goal goal = goals.get(i);

                Double value = candidate.nutrients().get(goal.nutrient());

                if (value == null) {
                    continue;
                }

                double weight = switch (i) {
                    case 0 -> 3.0;
                    case 1 -> 2.0;
                    default -> 1.0;
                };

                double score = calculateGoalScore(value, goal);

                totalScore += score * weight;
                totalWeight += weight;

                if (i == 0) {
                    // 영어 화면 번역(sentences_en.txt)과 맞도록 "나트륨 520.0 mg 수준으로 …" (값과 단위 사이 띄움)
                    reason = goal.nutrient() + " "
                            + format(value) + " " + goal.unit()
                            + " 수준으로 목표를 고려했습니다.";
                }
            }

            if (totalWeight == 0) {
                continue;
            }

            double finalScore = totalScore / totalWeight;

            // 에너지 목표가 별도로 없다면 하루 권장 에너지의 1/3에 가까운 식단을 선호
            if (!candidate.nutrients().containsKey(ENERGY)) {
                // 에너지 정보가 없으면 에너지 점수는 적용하지 않음
            }

            ranked.add(new RankedRecipe(
                    toCard(candidate.recipe(), candidate.nutrients(), reason),
                    finalScore
            ));
        }

        ranked.sort(
                Comparator.comparingDouble(RankedRecipe::score).reversed()
        );

        return ranked;
    }

    private double calculateGoalScore(
            double value,
            PersonalGoalService.Goal goal) {

        Double min = goal.min();
        Double max = goal.max();

        return switch (goal.type()) {

            case MAX -> {
                if (max == null || max <= 0) {
                    yield 0.5;
                }

                if (value <= max / 3.0) {
                    yield 1.0;
                }

                yield clamp(max / value);
            }

            case MIN -> {
                if (min == null || min <= 0) {
                    yield 0.5;
                }

                if (value >= min) {
                    yield 1.0;
                }

                yield clamp(value / min);
            }

            case RANGE -> {
                if (min == null || max == null || max <= 0) {
                    yield 0.5;
                }

                if (value >= min && value <= max) {
                    yield 1.0;
                }

                if (value < min) {
                    yield clamp(value / min);
                }

                yield clamp(max / value);
            }
        };
    }

    private List<RankedRecipe> rankGenerally(List<Candidate> candidates) {

        List<RankedRecipe> ranked = new ArrayList<>();

        for (Candidate candidate : candidates) {

            Map<String, Double> nutrients = candidate.nutrients();

            double score = 0;
            double weight = 0;

            // 나트륨이 낮을수록 높은 점수
            if (nutrients.containsKey(SODIUM)) {
                score += clamp(1.0 - nutrients.get(SODIUM) / 2300.0) * 0.30;
                weight += 0.30;
            }

            // 단백질이 적절히 포함된 레시피 선호
            if (nutrients.containsKey(PROTEIN)) {
                score += clamp(nutrients.get(PROTEIN) / 30.0) * 0.20;
                weight += 0.20;
            }

            // 에너지는 지나치게 높거나 낮지 않은 범위를 선호
            if (nutrients.containsKey(ENERGY)) {
                double energy = nutrients.get(ENERGY);
                double energyScore = 1.0 - Math.min(
                        Math.abs(energy - 500.0) / 500.0,
                        1.0
                );

                score += energyScore * 0.20;
                weight += 0.20;
            }

            // 당류가 낮을수록 높은 점수
            if (nutrients.containsKey(SUGAR)) {
                score += clamp(1.0 - nutrients.get(SUGAR) / 50.0) * 0.10;
                weight += 0.10;
            }

            // 포화지방이 낮을수록 높은 점수
            if (nutrients.containsKey(SATURATED_FAT)) {
                score += clamp(1.0 - nutrients.get(SATURATED_FAT) / 20.0) * 0.10;
                weight += 0.10;
            }

            // 식이섬유가 많을수록 높은 점수
            if (nutrients.containsKey(FIBER)) {
                score += clamp(nutrients.get(FIBER) / 10.0) * 0.10;
                weight += 0.10;
            }

            if (weight == 0) {
                continue;
            }

            ranked.add(new RankedRecipe(
                    toCard(
                            candidate.recipe(),
                            nutrients,
                            "영양 균형을 고려한 추천 레시피입니다."
                    ),
                    score / weight
            ));
        }

        ranked.sort(
                Comparator.comparingDouble(RankedRecipe::score).reversed()
        );

        return ranked;
    }

    private HomeRecipeCard toCard(
            Recipe recipe,
            Map<String, Double> nutrients,
            String reason) {

        return new HomeRecipeCard(
                recipe.getId(),
                recipe.getName(),
                recipe.getCategory(),
                recipe.getCookingMethod(),
                recipe.getMainImage(),
                nutrients.get(ENERGY),
                nutrients.get(PROTEIN),
                nutrients.get(SODIUM),
                reason
        );
    }

    private double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }

    private String format(double value) {
        return String.format("%.1f", value);
    }

    public record HomeRecipeCard(
            Long id,
            String name,
            String category,
            String cookingMethod,
            String mainImage,
            Double energy,
            Double protein,
            Double sodium,
            String recommendationReason
    ) {}

    public record RecommendationResult(
            List<HomeRecipeCard> recipes,
            boolean personalized,
            String title,
            String description
    ) {}

    private record Candidate(
            Recipe recipe,
            Map<String, Double> nutrients
    ) {}

    private record RankedRecipe(
            HomeRecipeCard card,
            double score
    ) {}
}

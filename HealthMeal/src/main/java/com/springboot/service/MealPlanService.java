package com.springboot.service;

import com.springboot.domain.NutritionGoal;
import com.springboot.pipeline.MealItemLoader.Situation;
import com.springboot.pipeline.MealItemLoader.Slot;
import com.springboot.repository.RecipeRepository;
import com.springboot.service.MealPlanner.Combo;
import com.springboot.service.MealPlanner.Food;
import com.springboot.service.MealPlanner.Target;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

/** 상황(편의점·외식·직접 조리)과 영양 목표에 맞는 한 끼 조합 추천 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MealPlanService {

	public static final int PAGE_SIZE = 6;

	private final JdbcTemplate jdbc;
	private final HealthCheckupService checkupService;
	private final RecipeRepository recipeRepository;
	private final PersonalGoalService goalService;
	private final com.springboot.i18n.Translator translator;

	/** 기본값: 회원의 성별과 주목표. personal이 있으면 한 끼 기준을 개인 하루 기준·목표로 계산한다 */
	public record Defaults(String sex, NutritionGoal goal, boolean fromCheckup, PersonalGoalService.Personal personal, String excludedFoods) {
		public boolean personalized() {
			return personal != null && (personal.reference().personalized() || !personal.goals().isEmpty());
		}
	}

	public record Plan(Situation situation, NutritionGoal goal, String sex, Target target, List<Combo> combos,
					   Map<String, Long> recipeIds, int candidateCount, MealPlanner.Status status, List<String> excluded, int excludedCount) {
	}

	public Defaults defaults(String username) {
		if (username == null) return new Defaults(null, null, false, null, null);
		var personal = goalService.personal(username);
		NutritionGoal goal = personal.primaryPreset().orElseGet(() -> checkupService.list(username).stream().findFirst()
				.flatMap(s -> checkupService.detail(username, s.id()))
				.flatMap(d -> d.evaluation().recommendedGoals().stream().findFirst()).orElse(null));
		boolean any = personal.sex() != null || goal != null;
		String excluded = goalService.profileForm(username).map(com.springboot.dto.ProfileForm::getExcludedFoods).orElse(null);
		return new Defaults(personal.sex(), goal, any, personal, excluded);
	}

	public Plan plan(Situation situation, NutritionGoal goal, String sex, int page) {
		return plan(situation, goal, sex, page, null, List.of());
	}

	public Plan plan(Situation situation, NutritionGoal goal, String sex, int page, PersonalGoalService.Personal personal) {
		return plan(situation, goal, sex, page, personal, List.of());
	}

	/** 제외 식품 낱말을 쉼표로 나눈다 */
	public static List<String> words(String text) {
		if (text == null) return List.of();
		return Arrays.stream(text.split("[,，]")).map(String::trim).filter(w -> !w.isEmpty()).distinct().limit(20).toList();
	}

	/** personal이 있으면 개인 하루 기준·목표(÷3)로 한 끼 기준을 만든다 */
	public Plan plan(Situation situation, NutritionGoal goal, String sex, int page, PersonalGoalService.Personal personal, List<String> excluded) {
		List<Food> foods = jdbc.query("""
						SELECT id, slot, name, maker, serving_grams, energy, protein, fat, carbohydrate, sugar, sodium, source_code, saturated_fat, fiber
						FROM meal_items WHERE situation = ?""",
				new RowMapper<Food>() {
					@Override
					public Food mapRow(ResultSet rs, int rowNum) throws SQLException {
						return new Food(rs.getLong(1), Slot.valueOf(rs.getString(2)), rs.getString(3), rs.getString(4), (Double) rs.getObject(5),
								rs.getDouble(6), (Double) rs.getObject(7), (Double) rs.getObject(8), (Double) rs.getObject(9), (Double) rs.getObject(10),
								rs.getDouble(11), rs.getString(12), (Double) rs.getObject(13), (Double) rs.getObject(14));
					}
				},
				situation.name());
		Target target = personal == null ? MealPlanner.target(goal, sex) : MealPlanner.personalized(goal, sex,
				personal.reference().energy(),
				personal.goal(com.springboot.goal.GoalRules.ENERGY).map(PersonalGoalService.Goal::max).orElse(null),
				personal.goal(com.springboot.goal.GoalRules.SODIUM).map(PersonalGoalService.Goal::max).orElse(personal.reference().sodiumMax()),
				personal.goal(com.springboot.goal.GoalRules.PROTEIN).map(PersonalGoalService.Goal::min).orElse(personal.reference().proteinMin()),
				personal.goal(com.springboot.goal.GoalRules.SUGAR).map(PersonalGoalService.Goal::max).orElse(personal.reference().sugarMax()),
				personal.goal(com.springboot.goal.GoalRules.CARB).map(PersonalGoalService.Goal::min).orElse(null),
				personal.goal(com.springboot.goal.GoalRules.CARB).map(PersonalGoalService.Goal::max).orElse(null),
				personal.goal(com.springboot.goal.GoalRules.SAT_FAT).map(PersonalGoalService.Goal::max).orElse(null),
				personal.goal(com.springboot.goal.GoalRules.FIBER).map(PersonalGoalService.Goal::min).orElse(null));
		// 제외 낱말: 적은 말 + 같은 뜻 + 그 식품에만 있는 부위 이름(소고기 → 차돌박이·살치살…) + 영어 낱말
		Set<String> words = expandEnglish(excluded, foods, translator::en);
		words.addAll(relatedWords(excluded));
		// 직접 조리(레시피)는 재료로도 거른다: 재료 이름이나 연결된 식품 이름에 낱말이 있으면 그 레시피 이름을 제외 목록에
		if (situation == Situation.HOME) words.addAll(recipesWithIngredient(words, foods));
		var result = MealPlanner.recommend(situation, foods, target, goal, words, Math.max(page, 0), PAGE_SIZE);
		List<Combo> combos = result.combos();

		// 직접 조리는 레시피 상세(감량·대체)로 이어 준다: 레시피 번호 → 지금 id
		Map<String, Long> recipeIds = new HashMap<>();
		if (situation == Situation.HOME) {
			Set<String> seqs = new HashSet<>();
			combos.forEach(c -> c.items().forEach(f -> {
				if (f.slot() != Slot.STAPLE && f.sourceCode() != null) seqs.add(f.sourceCode());
			}));
			if (!seqs.isEmpty()) recipeRepository.findIdsBySeqs(seqs).forEach(r -> recipeIds.put((String) r[0], ((Number) r[1]).longValue()));
		}
		return new Plan(situation, goal, sex, target, combos, recipeIds, foods.size(),
				foods.isEmpty() ? MealPlanner.Status.INSUFFICIENT_DATA : result.status(), excluded, result.excludedFoods());
	}

	/** 같은 식품을 부르는 다른 이름 (식품 DB는 "소고기"로 적는다) */
	private static final Map<String, List<String>> ALIASES = Map.of(
			"소고기", List.of("쇠고기", "한우", "우육"),
			"쇠고기", List.of("소고기", "한우", "우육"),
			"돼지고기", List.of("돈육", "제육"),
			"닭고기", List.of("계육", "치킨"));
	/** 식품 이름 괄호 속에 있지만 부위·품종이 아닌 말 (조리 방법 등) */
	private static final Set<String> NOT_PARTS = Set.of("석쇠");

	/**
	 * 한국어 제외 낱말 → 같은 뜻의 말 + 식품 DB에서 그 식품에만 나오는 괄호 속 이름.
	 * 예: "소고기" → "소고기, 한우(1++등급), 양지(차돌박이), 생것"의 차돌박이. 등심처럼 돼지고기에도 있는 말은 쓰지 않는다
	 */
	public Set<String> relatedWords(List<String> excluded) {
		Set<String> out = new HashSet<>();
		for (String w : excluded) {
			if (w.chars().noneMatch(c -> c >= '가' && c <= '힣')) continue;
			out.addAll(ALIASES.getOrDefault(w, List.of()));
			List<String> names = jdbc.queryForList("SELECT name FROM foods WHERE name LIKE ?", String.class, w + ",%");
			if (names.isEmpty()) continue;
			Set<String> terms = new HashSet<>();
			java.util.regex.Matcher m;
			for (String n : names) {
				m = java.util.regex.Pattern.compile("\\(([^()]*)\\)").matcher(n);
				while (m.find()) {
					for (String part : m.group(1).split("[,/·]")) {
						String t = part.strip();
						if (t.matches("[가-힣]{2,}") && !NOT_PARTS.contains(t)) terms.add(t);
					}
				}
			}
			for (String t : terms) {
				// 다른 식품 이름에도 나오면 쓰지 않는다 (돼지고기 등심 ≠ 소고기)
				Integer other = jdbc.queryForObject("SELECT COUNT(*) FROM foods WHERE name LIKE ? AND name NOT LIKE ?", Integer.class,
						"%" + t + "%", w + ",%");
				if (other != null && other == 0) out.add(t);
			}
		}
		return out;
	}

	/** 직접 조리 후보 중 재료(재료 이름 또는 연결된 식품 이름)에 낱말이 들어 있는 레시피의 이름 */
	public Set<String> recipesWithIngredient(Set<String> words, List<Food> foods) {
		List<String> korean = words.stream().map(String::strip).filter(w -> w.chars().anyMatch(c -> c >= '가' && c <= '힣')).toList();
		if (korean.isEmpty()) return Set.of();
		StringBuilder where = new StringBuilder();
		List<Object> params = new ArrayList<>();
		for (String w : korean) {
			if (!where.isEmpty()) where.append(" OR ");
			where.append("ri.name LIKE ? OR f.name LIKE ?");
			params.add("%" + w + "%");
			params.add("%" + w + "%");
		}
		Set<String> seqs = new HashSet<>(jdbc.queryForList("SELECT DISTINCT r.seq FROM recipes r JOIN recipe_ingredients ri ON ri.recipe_id = r.id "
				+ "LEFT JOIN foods f ON f.id = ri.food_id WHERE r.owner_id IS NULL AND (" + where + ")", String.class, params.toArray()));
		Set<String> out = new HashSet<>();
		for (Food f : foods) {
			if (f.slot() != Slot.STAPLE && f.sourceCode() != null && seqs.contains(f.sourceCode())) out.add(f.name());
		}
		return out;
	}

	/**
	 * 영어로 적은 제외 식품("shrimp")은 영어 이름 번역에 그 낱말이 들어간 품목의 한국어 이름으로 바꿔 함께 거른다.
	 * 한국어 낱말은 그대로 (품목 이름에 들어 있으면 제외). 번역이 없는 품목은 영어 낱말로 걸러지지 않는다
	 */
	static Set<String> expandEnglish(List<String> words, List<Food> foods, java.util.function.Function<String, String> toEnglish) {
		Set<String> out = new HashSet<>(words);
		List<String> english = words.stream().filter(w -> w.chars().noneMatch(c -> c >= '가' && c <= '힣'))
				.map(w -> w.toLowerCase(Locale.ROOT)).filter(w -> w.length() >= 2).toList();
		if (english.isEmpty()) return out;
		for (Food f : foods) {
			String en = toEnglish.apply(f.name());
			if (en == null) continue;
			String lower = en.toLowerCase(Locale.ROOT);
			if (english.stream().anyMatch(w -> java.util.regex.Pattern.compile("\\b" + java.util.regex.Pattern.quote(w)).matcher(lower).find())) {
				out.add(f.name());
			}
		}
		return out;
	}
}

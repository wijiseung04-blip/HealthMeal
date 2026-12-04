package com.springboot.pipeline;

import com.springboot.nutrition.NutritionEngine;
import com.springboot.service.RecipeNutritionService;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** 실제 원본 전체를 H2에 적재하고, DB 경로(API)와 오프라인 경로의 계산 결과가 같은지 확인한다 */
@SpringBootTest
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class RecipePipelineIntegrationTest {

	@Autowired FoodLoader foodLoader;
	@Autowired RecipeLoader recipeLoader;
	@Autowired RecipeNutritionService service;
	@Autowired JdbcTemplate jdbc;
	@Autowired MockMvc mvc;
	@Autowired com.springboot.service.SubstitutionService substitutionService;
	@Autowired com.springboot.service.MemberService memberService;
	@Autowired com.springboot.repository.SavedRecipeRepository savedRepository;
	@Autowired MealItemLoader mealItemLoader;
	@Autowired com.springboot.service.MealPlanService mealPlanService;
	@Autowired com.springboot.service.MyRecipeService myRecipeService;

	@BeforeAll
	void load() throws Exception {
		foodLoader.load();
		recipeLoader.load();
	}

	@Test
	void 전체_원본이_적재된다() {
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM foods", Integer.class)).isEqualTo(3821); // 국가표준 2765 + 수산물 보충 1055 + 물
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recipes WHERE owner_id IS NULL", Integer.class)).isEqualTo(1156);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recipe_ingredients ri JOIN recipes r ON r.id = ri.recipe_id WHERE r.owner_id IS NULL",
				Integer.class)).isEqualTo(13138);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recipe_steps", Integer.class)).isPositive();
	}

	@Test
	void DB_경로와_오프라인_경로의_계산이_같다() throws Exception {
		List<FoodRecord> foods = FoodSources.loadAll();
		var offline = IngredientResolver.resolveAll(foods);
		var source = NutritionCheck.source(foods);
		for (String seq : List.of("720", "3764", "219", "927")) {
			var data = offline.stream().filter(d -> d.raw().path("RCP_SEQ").asString("").equals(seq)).findFirst().orElseThrow();
			var expected = NutritionEngine.calculate(NutritionCheck.toItems(data.ingredients()), NutritionEngine.KEY_NUTRIENTS, source);

			Long id = jdbc.queryForObject("SELECT id FROM recipes WHERE seq = ?", Long.class, seq);
			var actual = service.calculate(id).orElseThrow().result();
			for (String n : NutritionEngine.KEY_NUTRIENTS) {
				assertThat(actual.totals().get(n)).as(seq + " " + n).isCloseTo(expected.totals().get(n), within(1e-6));
				assertThat(actual.coverage(n)).as(seq + " " + n).isEqualTo(expected.coverage(n));
			}
		}
	}

	@Test
	void 비회원도_영양_계산_API를_조회한다() throws Exception {
		Long id = jdbc.queryForObject("SELECT id FROM recipes WHERE seq = '720'", Long.class);
		mvc.perform(get("/api/recipes/" + id + "/nutrition"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.recipeName").value("무대하무침"))
				.andExpect(jsonPath("$.result.totals.나트륨").isNumber())
				.andExpect(jsonPath("$.result.coverage.totalItems").value(9));
		mvc.perform(get("/api/recipes/999999/nutrition")).andExpect(status().isNotFound());
	}

	@Test
	void 비회원도_영양_퀴즈_게임을_하고_문제_재료를_받는다() throws Exception {
		mealItemLoader.load();
		mvc.perform(get("/game"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("/js/nutrition-game.js")))
				.andExpect(content().string(containsString("data-nutrient=\"SODIUM\"")))
				.andExpect(content().string(containsString("data-role=\"toMeals\"")));
		for (var n : com.springboot.game.GameService.Nutrient.values()) {
			String json = mvc.perform(get("/api/game/foods").param("nutrient", n.name()))
					.andExpect(status().isOk())
					.andExpect(jsonPath("$.nutrient").value(n.name()))
					.andExpect(jsonPath("$.unit").value(n.unit))
					.andExpect(jsonPath("$.goal").value(n.goal))
					.andReturn().getResponse().getContentAsString();
			var deck = tools.jackson.databind.json.JsonMapper.builder().build().readTree(json);
			var foods = deck.get("foods");
			assertThat(foods.size()).as(n.name()).isBetween(100, 300);
			java.util.Set<String> names = new java.util.HashSet<>();
			foods.forEach(f -> {
				assertThat(f.get("value").asDouble()).isPositive();
				assertThat(names.add(f.get("name").asString())).as("같은 이름은 한 번만").isTrue();
			});
		}
		mvc.perform(get("/api/game/foods").param("nutrient", "DROP TABLE")).andExpect(status().isBadRequest());
	}

	@Test
	void 비회원도_레시피를_검색한다() throws Exception {
		mvc.perform(get("/recipes"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("1156개 레시피")));
		mvc.perform(get("/recipes").param("q", "무대하"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("무대하무침")))
				.andExpect(content().string(containsString("1개 레시피")));
		mvc.perform(get("/recipes").param("category", "국&찌개"))
				.andExpect(status().isOk())
				.andExpect(content().string(not(containsString("1156개 레시피"))));
	}

	@Test
	void 레시피_상세에_영양정보_재료_조리순서가_나온다() throws Exception {
		Long id = jdbc.queryForObject("SELECT id FROM recipes WHERE seq = '720'", Long.class);
		mvc.perform(get("/recipes/" + id))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("무대하무침")))
				.andExpect(content().string(containsString("나트륨")))
				.andExpect(content().string(containsString("통깨 0.2g")))
				.andExpect(content().string(containsString("모든 재료")))
				.andExpect(content().string(not(containsString("실제보다 낮을 수 있습니다"))));
	}

	@Test
	void 미확인_재료가_있으면_하한값_안내가_나온다() throws Exception {
		Long id = jdbc.queryForObject("SELECT id FROM recipes WHERE seq = '927'", Long.class);
		mvc.perform(get("/recipes/" + id))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("실제보다 낮을 수 있습니다")))
				.andExpect(content().string(containsString("소금 적당량")));
	}

	@Test
	void 없는_레시피는_404_화면이다() throws Exception {
		// 11장 @ExceptionHandler: 레시피 전용 오류 페이지에 요청 번호와 주소
		mvc.perform(get("/recipes/999999")).andExpect(status().isNotFound())
				.andExpect(content().string(containsString("레시피를 찾을 수 없습니다")))
				.andExpect(content().string(containsString("번호 999999")))
				.andExpect(content().string(containsString("/recipes/999999")));
		// 8장 다국어: lang=en 이면 영어 메시지
		mvc.perform(get("/recipes/999999").param("lang", "en")).andExpect(status().isNotFound())
				.andExpect(content().string(containsString("Recipe not found")))
				.andExpect(content().string(containsString(">Recipes</a>")));
	}

	private Long recipeId(String seq) {
		return jdbc.queryForObject("SELECT id FROM recipes WHERE seq = ?", Long.class, seq);
	}

	@Test
	void 저나트륨_목표면_조미료를_감량하고_계산으로_판정한다() {
		// 무대하무침: 모든 재료 계산됨, 간장 2g(조미료류)
		var s = substitutionService.suggest(recipeId("720"), com.springboot.domain.NutritionGoal.LOW_SODIUM).orElseThrow();
		var soy50 = s.options().stream().filter(o -> o.ingredient().equals("간장 2g") && o.ratio() == 0.5).findFirst().orElseThrow();

		assertThat(soy50.type()).isEqualTo(com.springboot.service.SubstitutionService.ChangeType.REDUCE);
		assertThat(soy50.gramsAfter()).isEqualTo(1.0);
		assertThat(soy50.goalComparison().delta()).isNegative();
		assertThat(soy50.goalComparison().rateKind()).isEqualTo(NutritionEngine.RateKind.EXACT);
		// 모든 후보는 나트륨을 실제로 줄인다
		assertThat(s.options()).allSatisfy(o -> assertThat(o.goalComparison().delta()).isNegative());
	}

	@Test
	void 검수_전_대체_규칙은_추천하지_않고_검수_대기로_안내한다() {
		// 실제 데이터에는 AI 교차검토로 확정된 규칙이 있으므로, 모두 확인 전인 상태를 만들어 확인한다
		jdbc.update("UPDATE substitute_pool SET confirmed = FALSE");
		var s = substitutionService.suggest(recipeId("720"), com.springboot.domain.NutritionGoal.LOW_CALORIE).orElseThrow();
		assertThat(s.options()).noneMatch(o -> o.type() == com.springboot.service.SubstitutionService.ChangeType.SUBSTITUTE);
		assertThat(s.pending()).extracting(p -> p.description()).anyMatch(d -> d.contains("올리고당"));
	}

	@Test
	void 검수된_대체_규칙은_계산해서_추천한다() {
		jdbc.update("UPDATE substitute_pool SET confirmed = TRUE WHERE source_food_code = 'C0110020009a'");
		try {
			var s = substitutionService.suggest(recipeId("720"), com.springboot.domain.NutritionGoal.LOW_CALORIE).orElseThrow();
			var sugar = s.options().stream()
					.filter(o -> o.ingredient().equals("설탕 1g") && o.type() == com.springboot.service.SubstitutionService.ChangeType.SUBSTITUTE)
					.findFirst().orElseThrow(); // 같은 설탕에 맛 내기 감량 후보도 있다
			assertThat(sugar.candidateFoodName()).isEqualTo("시럽, 올리고당");
			assertThat(sugar.goalComparison().delta()).isNegative();
			// 설탕 1g의 변화는 전체 에너지의 10%에 못 미친다
			assertThat(sugar.verdict()).isEqualTo(com.springboot.service.SubstitutionService.Verdict.NOT_ENOUGH);
		} finally {
			jdbc.update("UPDATE substitute_pool SET confirmed = FALSE");
		}
	}

	@Test
	void 조절_화면과_비교_화면이_나온다() throws Exception {
		Long id = recipeId("720");
		var option = substitutionService.suggest(id, com.springboot.domain.NutritionGoal.LOW_SODIUM).orElseThrow().options().getFirst();
		mvc.perform(get("/recipes/" + id + "/adjust").param("goal", "LOW_SODIUM"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("감량")));
		mvc.perform(get("/recipes/" + id + "/adjust").param("goal", "LOW_SODIUM").param("option", option.id()))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("대체 전")))
				.andExpect(content().string(containsString("바뀐 재료 목록")));
		mvc.perform(get("/recipes/" + id + "/adjust").param("goal", "NO_SUCH_GOAL")).andExpect(status().isBadRequest());
		mvc.perform(get("/api/recipes/" + id + "/substitutions").param("goal", "LOW_SODIUM"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.options[0].goalComparison.delta").isNumber());
	}

	@Test
	void 레시피와_맞춤_레시피를_CSV로_내려받는다() throws Exception {
		Long id = recipeId("720");
		mvc.perform(get("/recipes/" + id + "/download"))
				.andExpect(status().isOk())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Content-Disposition", containsString("attachment")))
				.andExpect(content().string(containsString("무대하무침")))
				.andExpect(content().string(containsString("간장 2g")))
				.andExpect(content().string(containsString("나트륨")));

		var option = substitutionService.suggest(id, com.springboot.domain.NutritionGoal.LOW_SODIUM).orElseThrow().options().getFirst();
		mvc.perform(get("/recipes/" + id + "/download").param("goal", "LOW_SODIUM").param("option", option.id()))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("적용한 변경")))
				.andExpect(content().string(containsString("변경 후")));
		mvc.perform(get("/recipes/999999/download")).andExpect(status().isNotFound());
	}

	private String newMember() {
		var f = new com.springboot.dto.SignupForm();
		f.setUsername("u" + java.util.UUID.randomUUID().toString().replace("-", "").substring(0, 12));
		f.setName("회원");
		f.setPassword("password123");
		f.setPasswordConfirm("password123");
		memberService.signup(f);
		return f.getUsername();
	}

	@Test
	void 맞춤_레시피를_저장하고_다시_적재해도_이력이_레시피를_찾는다() throws Exception {
		String username = newMember();
		Long id = recipeId("720");
		String option = substitutionService.suggest(id, com.springboot.domain.NutritionGoal.LOW_SODIUM).orElseThrow().options().getFirst().id();
		var save = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/recipes/" + id + "/adjust/save")
				.param("goal", "LOW_SODIUM").param("option", option)
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf());

		// 비회원은 로그인으로
		mvc.perform(save).andExpect(status().is3xxRedirection())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/login"));

		var asMember = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(username);
		mvc.perform(save.with(asMember)).andExpect(status().is3xxRedirection());
		mvc.perform(save.with(asMember)); // 같은 것을 다시 저장해도 하나만
		assertThat(savedRepository.findByMemberUsernameOrderBySavedAtDesc(username)).hasSize(1);

		mvc.perform(get("/mypage").with(asMember))
				.andExpect(content().string(containsString("저장한 맞춤 레시피")))
				.andExpect(content().string(containsString("무대하무침")))
				.andExpect(content().string(containsString("/recipes/" + id + "/adjust")));

		// 레시피를 다시 적재하면 id가 바뀌어도 원본 번호로 찾아간다
		recipeLoader.load();
		Long newId = recipeId("720");
		assertThat(newId).isNotEqualTo(id);
		mvc.perform(get("/mypage").with(asMember))
				.andExpect(content().string(containsString("/recipes/" + newId + "/adjust")));
		mvc.perform(get("/recipes/" + newId + "/adjust").param("goal", "LOW_SODIUM").param("option", option))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("대체 전")));
	}

	@Test
	void 다른_회원의_저장_이력은_지울_수_없다() throws Exception {
		String owner = newMember();
		String other = newMember();
		Long id = recipeId("720");
		String option = substitutionService.suggest(id, com.springboot.domain.NutritionGoal.LOW_SODIUM).orElseThrow().options().getFirst().id();
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/recipes/" + id + "/adjust/save")
				.param("goal", "LOW_SODIUM").param("option", option)
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(owner)));
		Long savedId = savedRepository.findByMemberUsernameOrderBySavedAtDesc(owner).getFirst().getId();

		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/mypage/saved/" + savedId + "/delete")
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(other)));
		assertThat(savedRepository.findById(savedId)).isPresent();
	}

	@Test
	void 없는_후보는_저장하지_않는다() throws Exception {
		String username = newMember();
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/recipes/" + recipeId("720") + "/adjust/save")
						.param("goal", "LOW_SODIUM").param("option", "999-REDUCE-0.5")
						.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
						.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(username)))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash().attribute("savedMessage", "저장할 후보를 찾을 수 없습니다."));
		assertThat(savedRepository.findByMemberUsernameOrderBySavedAtDesc(username)).isEmpty();
	}

	@Test
	void 국가표준에_없는_수산물은_표준데이터로_계산하고_출처를_표시한다() throws Exception {
		assertThat(jdbc.queryForList("SELECT source FROM data_versions", String.class))
				.contains("국가표준식품성분정보", "원재료성식품 표준데이터(수산물)");
		mvc.perform(get("/recipes/" + recipeId("281"))) // 백태순두부찌개: 바지락(30g)
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("바지락, 생것")))
				.andExpect(content().string(containsString("(수산물 표준데이터)")));
	}

	@Test
	void 레시피가_적재된_상태에서도_식품을_다시_적재할_수_있다() throws Exception {
		foodLoader.load(); // 레시피 재료가 식품을 참조하고 있어도 실패하지 않는다
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recipe_ingredients WHERE food_id IS NOT NULL", Integer.class)).isZero();

		recipeLoader.load(); // 다시 연결
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recipe_ingredients WHERE food_id IS NOT NULL", Integer.class)).isPositive();
	}

	@Test
	void 볶음_기름은_조리_순서를_근거로_감량하고_튀김_기름은_감량하지_않는다() {
		// 유자삼치구이: "팬에 기름을 두르고 구워"
		var grill = substitutionService.suggest(recipeId("509"), com.springboot.domain.NutritionGoal.LOW_CALORIE).orElseThrow();
		assertThat(grill.options()).anySatisfy(o -> {
			assertThat(o.ingredient()).contains("식용유");
			assertThat(o.basis()).startsWith("볶음·부침용 기름 — “").contains("두르고");
		});
		// 황태탕수육: 튀김기름은 줄이면 튀김이 안 되므로 후보가 아니라 안내만
		var fried = substitutionService.suggest(recipeId("442"), com.springboot.domain.NutritionGoal.LOW_CALORIE).orElseThrow();
		assertThat(fried.options()).noneMatch(o -> o.ingredient().contains("튀김기름"));
		assertThat(fried.pending()).anySatisfy(p -> assertThat(p.description()).contains("튀김 기름"));
	}

	@Test
	void 개인_레시피를_등록하면_주인만_보고_영양_계산과_감량을_쓴다() throws Exception {
		var csrf = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf();
		String owner = newMember();
		String other = newMember();
		var asOwner = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(owner);
		var asOther = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(other);
		var post = (java.util.function.Function<String, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder>)
				org.springframework.test.web.servlet.request.MockMvcRequestBuilders::post;

		// 미리보기는 저장하지 않는다
		int before = jdbc.queryForObject("SELECT COUNT(*) FROM recipes", Integer.class);
		mvc.perform(post.apply("/myrecipes").with(csrf).with(asOwner).param("action", "preview")
						.param("name", "우리집테스트볶음").param("ingredients", "양파 100g\n외계과일 30g"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("재료 분석 결과")))
				.andExpect(content().string(containsString("양파, 생것")))
				.andExpect(content().string(containsString("식품 미확인")));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recipes", Integer.class)).isEqualTo(before);

		String location = mvc.perform(post.apply("/myrecipes").with(csrf).with(asOwner)
						.param("name", "우리집테스트볶음").param("category", "반찬")
						.param("ingredients", "양파 100g\n돼지고기 등심 150g\n간장 15g\n\n참기름 5g\n외계과일 30g")
						.param("steps", "1. 양파를 채 썬다.\n2. 팬에 참기름을 두르고 고기를 볶는다."))
				.andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
		Long id = Long.valueOf(location.replace("/recipes/", ""));

		// 주인: 상세(영양 계산·내 레시피 표시)와 감량 후보
		mvc.perform(get("/recipes/" + id).with(asOwner))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("내 레시피")))
				.andExpect(content().string(containsString("양파, 생것")))
				.andExpect(content().string(containsString("양파를 채 썬다")));
		var suggestions = substitutionService.suggest(id, com.springboot.domain.NutritionGoal.LOW_SODIUM).orElseThrow();
		assertThat(suggestions.options()).anySatisfy(o -> assertThat(o.ingredient()).contains("간장"));

		// 다른 회원·비회원에게는 없는 레시피, 검색에도 나오지 않는다
		mvc.perform(get("/recipes/" + id).with(asOther)).andExpect(status().isNotFound());
		mvc.perform(get("/recipes/" + id)).andExpect(status().isNotFound());
		mvc.perform(get("/recipes/" + id + "/adjust").with(asOther)).andExpect(status().isNotFound());
		mvc.perform(get("/recipes/" + id + "/download")).andExpect(status().isNotFound());
		mvc.perform(get("/api/recipes/" + id + "/nutrition")).andExpect(status().isNotFound());
		mvc.perform(get("/recipes").param("q", "우리집테스트볶음").with(asOwner))
				.andExpect(content().string(org.hamcrest.Matchers.not(containsString("href=\"/recipes/" + id + "\""))));
		mvc.perform(get("/mypage").with(asOwner)).andExpect(content().string(containsString("우리집테스트볶음")));

		// 공공 레시피를 다시 적재해도 남고, 재료가 다시 분석된다
		recipeLoader.load();
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recipe_ingredients WHERE recipe_id = ? AND food_id IS NOT NULL", Integer.class, id))
				.isGreaterThanOrEqualTo(4);

		// 수정은 주인만, 삭제 후에는 없다
		mvc.perform(post.apply("/myrecipes/" + id).with(csrf).with(asOther).param("name", "남의것").param("ingredients", "물 100g"))
				.andExpect(status().isNotFound());
		mvc.perform(post.apply("/myrecipes/" + id).with(csrf).with(asOwner).param("name", "우리집테스트볶음2").param("ingredients", "양파 50g"))
				.andExpect(status().is3xxRedirection());
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recipe_ingredients WHERE recipe_id = ?", Integer.class, id)).isEqualTo(1);
		mvc.perform(post.apply("/myrecipes/" + id + "/delete").with(csrf).with(asOther));
		mvc.perform(get("/recipes/" + id).with(asOwner)).andExpect(status().isOk());
		mvc.perform(post.apply("/myrecipes/" + id + "/delete").with(csrf).with(asOwner));
		mvc.perform(get("/recipes/" + id).with(asOwner)).andExpect(status().isNotFound());
	}

	@Test
	void 상황과_목표에_맞는_식사_조합을_추천한다() throws Exception {
		mealItemLoader.load();
		for (var situation : MealItemLoader.Situation.values()) {
			for (var goal : new com.springboot.domain.NutritionGoal[]{null, com.springboot.domain.NutritionGoal.LOW_SODIUM,
					com.springboot.domain.NutritionGoal.LOW_CALORIE, com.springboot.domain.NutritionGoal.HIGH_PROTEIN}) {
				var plan = mealPlanService.plan(situation, goal, "F", 0);
				var t = plan.target();
				assertThat(plan.combos()).as(situation + " " + goal).isNotEmpty();
				// 실제 데이터에서는 모든 목표를 지키는 조합이 있고, 그런 조합은 기준 안에 있다
				assertThat(plan.status()).as(situation + " " + goal).isEqualTo(com.springboot.service.MealPlanner.Status.TARGET_SATISFIED);
				assertThat(plan.combos().stream().filter(c -> c.status() == com.springboot.service.MealPlanner.Status.TARGET_SATISFIED)).allSatisfy(c -> {
					assertThat(c.totals().energy()).isBetween(t.energyMin(), t.energyMax());
					assertThat(c.totals().sodium()).isLessThanOrEqualTo(t.sodiumMax());
					assertThat(c.totals().protein()).isGreaterThanOrEqualTo(t.proteinMin());
					assertThat(c.score()).isLessThan(0.05);
				});
			}
		}
		// 직접 조리는 레시피 상세로 연결, 화면은 비회원도 본다
		var home = mealPlanService.plan(MealItemLoader.Situation.HOME, null, null, 0);
		assertThat(home.recipeIds()).isNotEmpty();
		mvc.perform(get("/meals").param("situation", "EATING_OUT").param("goal", "LOW_SODIUM"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("맞춤형 식사 조합 추천")))
				.andExpect(content().string(containsString("쌀밥 1공기")))
				.andExpect(content().string(containsString("600 mg 이하")));
		mvc.perform(get("/meals").param("situation", "HOME"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("href=\"/recipes/")));
	}

	@Test
	void 뺄_식품은_부위_이름과_레시피_재료로도_거른다() throws Exception {
		mealItemLoader.load();
		// 소고기 → 소고기에만 있는 부위(차돌박이 등)와 같은 뜻의 말, 돼지고기에도 있는 등심은 아니다
		var words = mealPlanService.relatedWords(List.of("소고기"));
		assertThat(words).contains("차돌박이", "쇠고기", "한우").doesNotContain("등심", "석쇠");
		// 직접 조리: 재료가 차돌박이(식품 DB "소고기, …, 양지(차돌박이)")인 차돌박이구이는 재료로 걸러진다
		var home = mealPlanService.plan(MealItemLoader.Situation.HOME, null, null, 0, null, List.of("소고기"));
		assertThat(home.excludedCount()).isGreaterThan(17);
		for (int page = 0; page < 5; page++) {
			mealPlanService.plan(MealItemLoader.Situation.HOME, null, null, page, null, List.of("소고기")).combos()
					.forEach(c -> c.items().forEach(f -> assertThat(f.name()).doesNotContain("차돌박이", "소고기", "쇠고기")));
		}
		var all = jdbc.queryForList("SELECT name FROM meal_items WHERE situation = 'HOME'", String.class);
		org.junit.jupiter.api.Assumptions.assumeTrue(all.contains("차돌박이구이"));
		assertThat(mealPlanService.recipesWithIngredient(java.util.Set.of("소고기"), jdbc.query(
				"SELECT id, slot, name, source_code FROM meal_items WHERE situation = 'HOME'",
				(rs, n) -> new com.springboot.service.MealPlanner.Food(rs.getLong(1), com.springboot.pipeline.MealItemLoader.Slot.valueOf(rs.getString(2)),
						rs.getString(3), null, null, 0, null, null, null, null, 0, rs.getString(4))))).contains("차돌박이구이");
	}

	@Test
	void 식사_조합을_저장하고_마이페이지에서_보고_지운다() throws Exception {
		mealItemLoader.load();
		var csrf = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf();
		String owner = newMember();
		String other = newMember();
		var asOwner = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(owner);
		var combo = mealPlanService.plan(MealItemLoader.Situation.HOME, com.springboot.domain.NutritionGoal.LOW_SODIUM, null, 0).combos().getFirst();
		String[] ids = combo.items().stream().map(f -> String.valueOf(f.id())).toArray(String[]::new);
		var save = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/meals/save")
				.param("situation", "HOME").param("goal", "LOW_SODIUM").param("items", ids).with(csrf);

		mvc.perform(save).andExpect(status().is3xxRedirection()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/login"));
		mvc.perform(save.with(asOwner)).andExpect(status().is3xxRedirection());
		mvc.perform(save.with(asOwner)); // 같은 조합은 하나만
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM saved_meals s JOIN users u ON u.id = s.member_id WHERE u.username = ?",
				Integer.class, owner)).isEqualTo(1);

		// 식사 후보를 다시 적재해도(품목 id가 바뀌어도) 저장 시점 품목·합계가 남고, 레시피는 상세로 연결된다
		mealItemLoader.load();
		String first = combo.items().stream().filter(f -> f.slot() != MealItemLoader.Slot.STAPLE).findFirst().orElseThrow().name();
		mvc.perform(get("/mypage").with(asOwner))
				.andExpect(content().string(containsString("저장한 식사 조합")))
				.andExpect(content().string(containsString(first)))
				.andExpect(content().string(containsString("href=\"/recipes/")));

		// 상황이 다른 품목 id는 저장하지 않는다
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/meals/save")
				.param("situation", "CONVENIENCE").param("items", ids).with(csrf).with(asOwner))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash().attribute("savedMessage", "저장할 조합을 찾을 수 없습니다."));

		Long savedId = jdbc.queryForObject("SELECT s.id FROM saved_meals s JOIN users u ON u.id = s.member_id WHERE u.username = ?", Long.class, owner);
		var del = org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/mypage/meals/" + savedId + "/delete").with(csrf);
		mvc.perform(del.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(other)));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM saved_meals WHERE id = ?", Integer.class, savedId)).isEqualTo(1);
		mvc.perform(del.with(asOwner));
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM saved_meals WHERE id = ?", Integer.class, savedId)).isZero();
	}

	@Test
	void 같은_식품의_다른_부위와_묶음_제안을_만들고_1일_기준치로_비교한다() throws Exception {
		var lowCal = com.springboot.domain.NutritionGoal.LOW_CALORIE;
		var types = com.springboot.service.SubstitutionService.ChangeType.class;
		var ids = jdbc.queryForList("SELECT id FROM recipes WHERE owner_id IS NULL ORDER BY id", Long.class);

		// 삼겹살 → 안심처럼 같은 식품의 다른 부위 (식감 영향 보통, 근거 표시)
		var variant = ids.stream().flatMap(id -> substitutionService.suggest(id, lowCal).orElseThrow().options().stream()
						.filter(o -> o.type() == com.springboot.service.SubstitutionService.ChangeType.VARIANT && o.candidateFoodName().contains("안심"))
						.map(o -> java.util.Map.entry(id, o)))
				.findFirst().orElseThrow();
		assertThat(variant.getValue().impact()).isEqualTo(com.springboot.service.SubstitutionService.Impact.MEDIUM);
		assertThat(variant.getValue().basis()).contains("같은 식품");
		assertThat(variant.getValue().goalComparison().delta()).isNegative();

		// 하나로는 10%에 못 미칠 때 묶음: 적용하면 바뀐 재료가 2개 이상, 비교에 1일 기준치 대비
		var bundle = ids.stream().flatMap(id -> substitutionService.suggest(id, lowCal).orElseThrow().options().stream()
						.filter(o -> o.type() == com.springboot.service.SubstitutionService.ChangeType.BUNDLE).map(o -> java.util.Map.entry(id, o)))
				.findFirst().orElseThrow();
		assertThat(bundle.getValue().parts()).hasSizeGreaterThanOrEqualTo(2);
		var applied = substitutionService.apply(bundle.getKey(), lowCal, bundle.getValue().id()).orElseThrow();
		assertThat(applied.changedLines()).hasSize(bundle.getValue().parts().size());
		assertThat(applied.sideEffects()).isEmpty(); // 다른 영양소를 나쁘게 하는 후보는 묶음에 넣지 않는다
		var energy = applied.comparisons().stream().filter(c -> c.nutrient().equals("에너지")).findFirst().orElseThrow();
		assertThat(applied.dailyPercent("에너지", energy.before())).isEqualTo(energy.before() / 2000 * 100);

		mvc.perform(get("/recipes/" + bundle.getKey() + "/adjust").param("goal", "LOW_CALORIE").param("option", bundle.getValue().id()))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("묶음 제안")))
				.andExpect(content().string(containsString("1일 기준치 대비")))
				.andExpect(content().string(containsString("맛·식감 영향")))
				.andExpect(content().string(containsString("재료별 조리 역할")));

		// 묶음도 맞춤 레시피로 저장된다
		String member = newMember();
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/recipes/" + bundle.getKey() + "/adjust/save")
				.param("goal", "LOW_CALORIE").param("option", bundle.getValue().id())
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(member)));
		assertThat(savedRepository.findByMemberUsernameOrderBySavedAtDesc(member)).singleElement()
				.satisfies(r -> assertThat(r.getChangeType()).isEqualTo("BUNDLE"));
	}

	@Test
	void 재료_역할을_저장하고_같은_조리_역할일_때만_대체하며_대체와_감량을_함께_제안한다() {
		// 적재하면 공공 레시피 재료마다 역할 2축이 저장된다
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ingredient_analysis", Integer.class)).isGreaterThan(5000);
		assertThat(jdbc.queryForList("SELECT DISTINCT culinary_role FROM ingredient_analysis", String.class))
				.contains("MAIN", "SEASONING", "COOKING_MEDIUM", "MOISTURE");

		String owner = newMember();
		var form = new com.springboot.dto.MyRecipeForm();
		form.setName("버터양파볶음");
		form.setIngredients("버터 20g\n양파 100g");
		form.setSteps("팬에 버터를 두르고 양파를 볶는다.");
		Long pan = myRecipeService.create(owner, form);
		var cookie = new com.springboot.dto.MyRecipeForm();
		cookie.setName("버터반죽");
		cookie.setIngredients("버터 20g\n밀가루 100g");
		cookie.setSteps("버터와 밀가루를 섞어 반죽한 뒤 오븐에 굽는다.");
		Long dough = myRecipeService.create(owner, cookie);
		// 개인 레시피도 저장할 때 역할이 기록된다
		assertThat(jdbc.queryForObject("SELECT culinary_role FROM ingredient_analysis a JOIN recipe_ingredients ri ON ri.id = a.recipe_ingredient_id "
				+ "WHERE a.recipe_id = ? AND ri.name LIKE '버터%'", String.class, pan)).isEqualTo("COOKING_MEDIUM");

		jdbc.update("UPDATE substitute_pool SET confirmed = TRUE WHERE source_food_code = 'N0080000009a'");
		try {
			var s = substitutionService.suggest(pan, com.springboot.domain.NutritionGoal.LOW_CALORIE).orElseThrow();
			assertThat(s.analyses().getFirst().culinary()).isEqualTo(com.springboot.nutrition.IngredientAnalysis.CulinaryRole.COOKING_MEDIUM);
			// 올리브유는 1g당 열량이 버터보다 높아 1:1 대체만으로는 줄지 않지만, 대체 + 30% 감량은 줄어든다
			assertThat(s.options()).anySatisfy(o -> {
				assertThat(o.type()).isEqualTo(com.springboot.service.SubstitutionService.ChangeType.COMBINED);
				assertThat(o.description()).contains("올리브유").contains("30%");
				assertThat(o.gramsAfter()).isEqualTo(14.0, org.assertj.core.data.Offset.offset(0.01));
				assertThat(o.basis()).contains("조리 매체");
			});
			assertThat(substitutionService.apply(pan, com.springboot.domain.NutritionGoal.LOW_CALORIE,
					s.options().stream().filter(o -> o.type() == com.springboot.service.SubstitutionService.ChangeType.COMBINED).findFirst().orElseThrow().id()))
					.hasValueSatisfying(a -> assertThat(a.afterLines().getFirst().foodCode()).isIn("N0170000009a", "N0180000009a"));

			// 반죽의 버터는 구조를 만들므로 기름으로 바꾸지 않는다
			var d = substitutionService.suggest(dough, com.springboot.domain.NutritionGoal.LOW_CALORIE).orElseThrow();
			assertThat(d.options()).noneMatch(o -> o.ingredient().startsWith("버터") && o.candidateFoodName() != null);
			assertThat(d.pending()).anySatisfy(p -> assertThat(p.description()).contains("구조 형성").contains("적용하지 않음"));
		} finally {
			jdbc.update("UPDATE substitute_pool SET confirmed = FALSE WHERE source_food_code = 'N0080000009a'");
		}
		myRecipeService.delete(owner, pan);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ingredient_analysis WHERE recipe_id = ?", Integer.class, pan)).isZero();
	}

	@Test
	void 저당_목표면_당류를_줄이는_감량_대체_후보를_낸다() {
		var s = substitutionService.suggest(recipeId("720"), com.springboot.domain.NutritionGoal.LOW_SUGAR).orElseThrow();
		assertThat(s.goal().getNutrient()).isEqualTo("당류");
		assertThat(s.options()).isNotEmpty().allSatisfy(o -> assertThat(o.goalComparison().delta()).isNegative());
		assertThat(s.options()).anySatisfy(o -> assertThat(o.ingredient()).contains("설탕"));
	}

	@Test
	void 포화지방과_식이섬유_목표로_레시피와_식사_조합을_조절한다() throws Exception {
		mealItemLoader.load();
		// 직접 조리 후보는 우리 엔진 값으로 1인분 포화지방·식이섬유를 채운다
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM meal_items WHERE situation = 'HOME' AND fiber IS NOT NULL", Integer.class)).isGreaterThan(50);
		assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM meal_items WHERE situation = 'EATING_OUT' AND saturated_fat IS NOT NULL", Integer.class))
				.isGreaterThan(50);
		var fat = mealPlanService.plan(MealItemLoader.Situation.HOME, com.springboot.domain.NutritionGoal.LOW_SAT_FAT, "F", 0);
		assertThat(fat.combos()).isNotEmpty();
		assertThat(fat.combos().getFirst().totals().saturatedFat()).isNotNull();
		var fiber = mealPlanService.plan(MealItemLoader.Situation.HOME, com.springboot.domain.NutritionGoal.HIGH_FIBER, "F", 0);
		assertThat(fiber.combos()).isNotEmpty();
		assertThat(fiber.combos().getFirst().totals().fiber()).isNotNull().isPositive();

		// 레시피 조절: 고식이섬유는 늘리는 방향의 후보만
		var up = recipeWithWhiteRice();
		if (up != null) {
			var s = substitutionService.suggest(up, com.springboot.domain.NutritionGoal.HIGH_FIBER).orElseThrow();
			assertThat(s.options()).allSatisfy(o -> assertThat(o.goalComparison().delta()).isPositive());
		}
		var down = substitutionService.suggest(recipeId("509"), com.springboot.domain.NutritionGoal.LOW_SAT_FAT).orElseThrow();
		assertThat(down.goal().getNutrient()).isEqualTo("총 포화 지방산");
		assertThat(down.options()).allSatisfy(o -> assertThat(o.goalComparison().delta()).isNegative());
	}

	/** 백미밥이 들어간 공공 레시피 (현미·귀리밥 대체 후보가 있는) */
	private Long recipeWithWhiteRice() {
		var ids = jdbc.queryForList("SELECT DISTINCT r.id FROM recipes r JOIN recipe_ingredients ri ON ri.recipe_id = r.id JOIN foods f ON f.id = ri.food_id "
				+ "WHERE f.code IN ('A013000A039a') AND r.owner_id IS NULL", Long.class);
		return ids.isEmpty() ? null : ids.getFirst();
	}

	@Test
	void 레시피를_별표로_즐겨찾기하고_다시_적재해도_마이페이지에_남는다() throws Exception {
		var csrf = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf();
		String member = newMember();
		var asMember = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(member);
		Long id = recipeId("720");

		// 비회원: 별은 로그인 링크, 누르면(POST) 로그인으로
		mvc.perform(get("/recipes/" + id)).andExpect(content().string(containsString("aria-label=\"로그인하고 즐겨찾기\"")));
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/recipes/" + id + "/favorite").with(csrf))
				.andExpect(status().is3xxRedirection()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/login"));

		// 회원: 빈 별 → 누르면 채워진 별, 마이페이지 목록
		mvc.perform(get("/recipes/" + id).with(asMember)).andExpect(content().string(containsString(">☆</button>")));
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/recipes/" + id + "/favorite").with(csrf).with(asMember))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/recipes/" + id));
		mvc.perform(get("/recipes/" + id).with(asMember))
				.andExpect(content().string(containsString(">★</button>")))
				.andExpect(content().string(containsString("aria-pressed=\"true\"")));
		String name = jdbc.queryForObject("SELECT name FROM recipes WHERE id = ?", String.class, id);
		mvc.perform(get("/mypage").with(asMember)).andExpect(content().string(containsString(">" + name + "</a>")));

		// 레시피를 다시 적재해 id가 바뀌어도 번호로 찾아간다
		recipeLoader.load();
		Long newId = recipeId("720");
		mvc.perform(get("/mypage").with(asMember)).andExpect(content().string(containsString("href=\"/recipes/" + newId + "\"")));
		mvc.perform(get("/recipes/" + newId).with(asMember)).andExpect(content().string(containsString(">★</button>")));

		// 다른 회원의 개인 레시피는 즐겨찾기할 수 없다
		Long privateId = jdbc.queryForList("SELECT id FROM recipes WHERE owner_id IS NOT NULL", Long.class).stream().findFirst().orElse(null);
		if (privateId != null) {
			mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/recipes/" + privateId + "/favorite")
					.with(csrf).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(newMember())))
					.andExpect(status().isNotFound());
		}

		// 다시 누르면 해제, 마이페이지에서 빼기
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/recipes/" + newId + "/favorite").with(csrf).with(asMember));
		mvc.perform(get("/recipes/" + newId).with(asMember)).andExpect(content().string(containsString(">☆</button>")));
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/recipes/" + newId + "/favorite").with(csrf).with(asMember));
		Long favId = jdbc.queryForObject("SELECT f.id FROM recipe_favorites f JOIN users u ON u.id = f.member_id WHERE u.username = ?", Long.class, member);
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/mypage/favorites/" + favId)
				.with(csrf).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(newMember())));
		org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM recipe_favorites WHERE id = ?", Integer.class, favId)).isEqualTo(1);
		// 13장: 폼의 _method=delete 숨은 파라미터 → DELETE 요청
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post("/mypage/favorites/" + favId).param("_method", "delete")
				.with(csrf).with(asMember));
		mvc.perform(get("/mypage").with(asMember)).andExpect(content().string(containsString("아직 없습니다. 레시피 상세 화면에서")));
	}

	@Test
	void 레시피_목록_카드의_별이_즐겨찾기를_보여_주고_바꾼다() throws Exception {
		var csrf = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf();
		String member = newMember();
		var asMember = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(member);
		Long id = recipeId("720");
		String name = jdbc.queryForObject("SELECT name FROM recipes WHERE id = ?", String.class, id);
		String star = "data-recipe-id=\"" + id + "\"";

		// 비회원: 별은 로그인 링크 (하트 모양 버튼은 없다)
		mvc.perform(get("/recipes").param("q", name))
				.andExpect(content().string(containsString("class=\"rl-star\" href=\"/login\"")))
				.andExpect(content().string(org.hamcrest.Matchers.not(containsString("rl-heart"))));
		// 회원: 아직 즐겨찾기 아님 → 빈 별
		mvc.perform(get("/recipes").param("q", name).with(asMember))
				.andExpect(content().string(containsString(star)))
				.andExpect(content().string(containsString("aria-pressed=\"false\"")));
		// REST로 추가(별을 누르면 favorite.js가 부르는 API) → 목록에서 채워진 별, 마이페이지에 보인다
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put("/api/favorites/" + id).with(csrf).with(asMember))
				.andExpect(status().isOk());
		mvc.perform(get("/recipes").param("q", name).with(asMember))
				.andExpect(content().string(containsString("class=\"rl-star on\"")))
				.andExpect(content().string(containsString("aria-pressed=\"true\"")));
		mvc.perform(get("/mypage").with(asMember)).andExpect(content().string(containsString(name)));
		// 다시 누르면(DELETE) 빈 별
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete("/api/favorites/" + id).with(csrf).with(asMember))
				.andExpect(status().isOk());
		mvc.perform(get("/recipes").param("q", name).with(asMember))
				.andExpect(content().string(org.hamcrest.Matchers.not(containsString("rl-star on"))));
	}

	@Test
	void 영어_화면에서_영어로_검색하면_영어_이름으로_찾는다() throws Exception {
		var session = new org.springframework.mock.web.MockHttpSession();
		mvc.perform(get("/recipes").param("lang", "en").session(session));
		// 한국어 이름에 '감자'가 없는 "그린매쉬드포테이토"도 영어 이름(…mashed potatoes…)으로 찾는다
		mvc.perform(get("/recipes").param("q", "potato").session(session))
				.andExpect(content().string(containsString("Cheese potato croquette")))
				.andExpect(content().string(containsString("Green mashed potatoes with spinach milk sauce")))
				.andExpect(content().string(not(containsString("0 recipes"))));
		// 대소문자 무관, 낱말 여러 개는 모두 들어 있어야
		mvc.perform(get("/recipes").param("q", "CHEESE Potato").session(session))
				.andExpect(content().string(containsString("Cheese potato croquette")))
				.andExpect(content().string(containsString("Sweet Potato Cheese Croquette")))
				.andExpect(content().string(containsString(">2 recipes<")));
		// 메시지의 작은따옴표(always-use-message-format=true라 ''로 적어야 한다)가 빠지지 않는다
		mvc.perform(get("/terms").session(session)).andExpect(content().string(containsString("HealthMeal&#39;s recommendations")));
		// 영어 화면에서도 한국어 검색은 그대로
		mvc.perform(get("/recipes").param("q", "감자").session(session))
				.andExpect(content().string(containsString("Cheese potato croquette")));
	}

	@Test
	void 기본_주소_HealthMeal_아래에서_모든_링크와_자원이_같은_경로를_쓴다() throws Exception {
		// server.servlet.context-path=/HealthMeal: 템플릿의 @{…}가 앞에 /HealthMeal을 붙여야 한다
		Long id = recipeId("720");
		var asMember = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(newMember());
		for (String path : List.of("/", "/recipes", "/recipes/" + id, "/recipes/recommended", "/meals", "/game", "/login", "/signup",
				"/terms", "/privacy", "/support", "/mypage", "/mypage/profile", "/mypage/goals", "/myrecipes/new")) {
			String html = mvc.perform(get("/HealthMeal" + path).contextPath("/HealthMeal").with(asMember))
					.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
			// href·src·action이 "/"로 시작하면 반드시 /HealthMeal/ 로 시작 (외부 주소 //… 와 # 는 제외)
			var m = java.util.regex.Pattern.compile("\\s(href|src|action)=\"(/[^/\"][^\"]*|/)\"").matcher(html);
			while (m.find()) {
				org.assertj.core.api.Assertions.assertThat(m.group(2)).as(path + " 의 " + m.group(1)).startsWith("/HealthMeal");
			}
		}
	}

	@Test
	void 즐겨찾기_REST_API는_PUT으로_추가하고_DELETE로_뺀다() throws Exception {
		var csrf = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf();
		var asMember = org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user(newMember());
		Long id = recipeId("720");
		var B = (java.util.function.BiFunction<String, String, org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder>)
				(method, url) -> org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request(org.springframework.http.HttpMethod.valueOf(method), url);
		mvc.perform(B.apply("PUT", "/api/favorites/" + id).with(csrf).with(asMember))
				.andExpect(status().isOk()).andExpect(jsonPath("$.favorite").value(true));
		mvc.perform(B.apply("PUT", "/api/favorites/" + id).with(csrf).with(asMember)) // 여러 번 보내도 같다
				.andExpect(jsonPath("$.favorite").value(true));
		mvc.perform(get("/api/favorites").with(asMember))
				.andExpect(status().isOk()).andExpect(jsonPath("$[0].recipeId").value(id));
		mvc.perform(B.apply("DELETE", "/api/favorites/" + id).with(csrf).with(asMember))
				.andExpect(jsonPath("$.favorite").value(false));
		mvc.perform(get("/api/favorites").with(asMember)).andExpect(jsonPath("$.length()").value(0));
		mvc.perform(B.apply("PUT", "/api/favorites/999999").with(csrf).with(asMember)).andExpect(status().isNotFound());
		// CSRF 토큰 없이 보내면 거부
		mvc.perform(B.apply("PUT", "/api/favorites/" + id).with(asMember)).andExpect(status().isForbidden());
	}
}

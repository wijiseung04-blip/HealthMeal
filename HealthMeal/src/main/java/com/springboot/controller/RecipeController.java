package com.springboot.controller;

import com.springboot.domain.NutritionGoal;
import com.springboot.service.RecipeService;
import com.springboot.service.RecipeExportService;
import com.springboot.service.SavedRecipeService;
import com.springboot.service.HomeRecipeRecommendationService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import java.security.Principal;
import com.springboot.service.SubstitutionService;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.ResponseStatus;
import com.springboot.exception.RecipeNotFoundException;
import com.springboot.exception.ResourceNotFoundException;

import java.nio.charset.StandardCharsets;

/** 레시피 검색·상세 화면 (비회원도 조회 가능). 매개변수 이름은 이클립스 빌드를 위해 모두 명시한다 */
@Controller
@RequestMapping("/recipes")
@RequiredArgsConstructor
public class RecipeController {

	private final RecipeService recipeService;
	private final SubstitutionService substitutionService;
	private final RecipeExportService exportService;
	private final SavedRecipeService savedRecipeService;
	private final com.springboot.service.MyRecipeService myRecipeService;
	private final com.springboot.service.PersonalGoalService goalService;
	private final com.springboot.service.FavoriteService favoriteService;
	private final org.springframework.context.MessageSource messageSource;
	private final HomeRecipeRecommendationService recommendationService;

	/** 개인 레시피는 주인만: 다른 사람에게는 없는 레시피처럼 404 */
	private void checkVisible(Long id, Principal principal) {
		if (!myRecipeService.canView(id, principal == null ? null : principal.getName())) {
			throw new RecipeNotFoundException(id);
		}
	}

	@GetMapping
	public String list(@RequestParam(name = "q", required = false) String q,
					   @RequestParam(name = "category", required = false) String category,
					   @RequestParam(name = "page", defaultValue = "0") int page,
					   @RequestParam(name = "goal", required = false) NutritionGoal goal,
					   Principal principal, Model model) {
		model.addAttribute("goal", goal);
		// 카드 오른쪽 위 별(★/☆): 로그인한 회원의 즐겨찾기 레시피 id
		model.addAttribute("favoriteIds", principal == null ? java.util.Set.of()
				: favoriteService.list(principal.getName()).stream().map(com.springboot.service.FavoriteService.Row::recipeId)
				.filter(java.util.Objects::nonNull).collect(java.util.stream.Collectors.toSet()));
		model.addAttribute("recipes", recipeService.search(q, category, page));
		model.addAttribute("categories", recipeService.categories());
		model.addAttribute("q", q);
		model.addAttribute("category", category);
		return "recipes/list";
	}
	
	/**
	 * 개인 영양 목표에 맞춘 추천 레시피 전체 보기
	 */
	@GetMapping("/recommended")
	public String recommended(
	        @RequestParam(name = "page", defaultValue = "0") int page,
	        Principal principal,
	        Model model) {

	    String username = principal == null ? null : principal.getName();

	    var result = recommendationService.recommendAll(username);

	    int pageSize = 12;
	    var allRecipes = result.recipes();

	    int totalPages = Math.max(1,
	            (int) Math.ceil((double) allRecipes.size() / pageSize));

	    int currentPage = Math.max(0, Math.min(page, totalPages - 1));

	    int start = currentPage * pageSize;
	    int end = Math.min(start + pageSize, allRecipes.size());

	    var pageRecipes = allRecipes.subList(start, end);

	    model.addAttribute("recipes", pageRecipes);
	    model.addAttribute("page", currentPage);
	    model.addAttribute("totalPages", totalPages);
	    model.addAttribute("personalized", result.personalized());
	    model.addAttribute("recommendationTitle", result.title());
	    model.addAttribute("recommendationDescription", result.description());

	    return "recipes/recommended";
	}

	/** 영양 목표에 맞춘 감량·대체 후보와 선택한 후보의 전후 비교 */
	@GetMapping("/{id}/adjust")
	public String adjust(@PathVariable("id") Long id,
						 @RequestParam(name = "goal", required = false) NutritionGoal requestedGoal,
						 @RequestParam(name = "option", required = false) String option,
						 Principal principal, Model model) {
		checkVisible(id, principal);
		// 목표를 고르지 않고 들어오면 회원의 주목표, 없으면 저나트륨
		NutritionGoal goal = requestedGoal != null ? requestedGoal : principal == null ? NutritionGoal.LOW_SODIUM
				: goalService.personal(principal.getName()).primaryPreset().orElse(NutritionGoal.LOW_SODIUM);
		model.addAttribute("suggestions", substitutionService.suggest(id, goal)
				.orElseThrow(() -> new RecipeNotFoundException(id)));
		model.addAttribute("goals", NutritionGoal.values());
		model.addAttribute("recipeId", id);
		if (option != null) {
			model.addAttribute("applied", substitutionService.apply(id, goal, option)
					.orElseThrow(() -> new ResourceNotFoundException("선택한 후보를 찾을 수 없습니다.")));
		}
		return "recipes/adjust";
	}

	/** 회원 전용(보안 설정상 POST는 로그인 필요): 선택한 감량·대체를 내 맞춤 레시피로 저장 */
	@PostMapping("/{id}/adjust/save")
	public String save(@PathVariable("id") Long id,
					   @RequestParam(name = "goal") NutritionGoal goal,
					   @RequestParam(name = "option") String option,
					   Principal principal, RedirectAttributes redirect) {
		checkVisible(id, principal);
		boolean ok = savedRecipeService.save(principal.getName(), id, goal, option).isPresent();
		redirect.addFlashAttribute("savedMessage", ok ? "내 맞춤 레시피로 저장했습니다. 마이페이지에서 다시 볼 수 있습니다." : "저장할 후보를 찾을 수 없습니다.");
		return "redirect:/recipes/" + id + "/adjust?goal=" + goal.name() + "&option=" + java.net.URLEncoder.encode(option, StandardCharsets.UTF_8);
	}

	/** 레시피 CSV 다운로드. goal·option을 주면 감량·대체를 적용한 맞춤 레시피 */
	@GetMapping("/{id}/download")
	public ResponseEntity<byte[]> download(@PathVariable("id") Long id,
										   @RequestParam(name = "goal", required = false) NutritionGoal goal,
										   @RequestParam(name = "option", required = false) String option,
										   Principal principal) {
		checkVisible(id, principal);
		var export = exportService.export(id, goal, option)
				.orElseThrow(() -> new RecipeNotFoundException(id));
		return ResponseEntity.ok()
				.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
				.header(HttpHeaders.CONTENT_DISPOSITION,
						ContentDisposition.attachment().filename(export.fileName(), StandardCharsets.UTF_8).build().toString())
				.body(export.content());
	}

	/** 즐겨찾기 켜기·끄기 (회원 전용: 보안 설정상 POST는 로그인 필요) */
	@PostMapping("/{id}/favorite")
	public String favorite(@PathVariable("id") Long id, Principal principal, java.util.Locale locale,
						   org.springframework.web.servlet.mvc.support.RedirectAttributes redirect) {
		boolean on = favoriteService.toggle(principal.getName(), id)
				.orElseThrow(() -> new RecipeNotFoundException(id));
		// 8장: 안내 문구도 메시지 리소스에서 현재 로케일로
		redirect.addFlashAttribute("favoriteMessage", messageSource.getMessage(on ? "favorite.added" : "favorite.removed", null, locale));
		return "redirect:/recipes/" + id;
	}

	@GetMapping("/{id}")
	public String detail(@PathVariable("id") Long id, @RequestParam(name = "goal", required = false) NutritionGoal goal,
						 Principal principal, Model model) {
		checkVisible(id, principal);
		model.addAttribute("mine", principal != null && myRecipeService.owns(principal.getName(), id));
		model.addAttribute("favorite", principal != null && favoriteService.isFavorite(principal.getName(), id));
		model.addAttribute("selectedGoal", goal);
		model.addAttribute("goals", NutritionGoal.values());
		model.addAttribute("recipe", recipeService.detail(id)
				.orElseThrow(() -> new RecipeNotFoundException(id)));
		return "recipes/detail";
	}

	/**
	 * 11장 @ExceptionHandler: 이 컨트롤러에서 레시피를 찾지 못하면 레시피 전용 오류 페이지로.
	 * 모델에 요청한 레시피 번호, 예외, 요청 URL을 담는다
	 */
	@ExceptionHandler(RecipeNotFoundException.class)
	@ResponseStatus(HttpStatus.NOT_FOUND)
	public org.springframework.web.servlet.ModelAndView handleError(jakarta.servlet.http.HttpServletRequest req, RecipeNotFoundException exception) {
		org.springframework.web.servlet.ModelAndView mav = new org.springframework.web.servlet.ModelAndView("error/recipe");
		mav.addObject("invalidRecipeId", String.valueOf(exception.getRecipeId())); // 숫자면 MessageFormat이 999,999로 바꾼다
		mav.addObject("exception", exception);
		mav.addObject("url", req.getRequestURI() + (req.getQueryString() == null ? "" : "?" + req.getQueryString()));
		return mav;
	}
}
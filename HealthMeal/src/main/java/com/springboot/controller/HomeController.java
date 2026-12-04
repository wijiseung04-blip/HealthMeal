package com.springboot.controller;

import com.springboot.service.HomeRecipeRecommendationService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

import java.security.Principal;

@Controller
@RequiredArgsConstructor
public class HomeController {

    private final HomeRecipeRecommendationService recommendationService;

    @GetMapping("/")
    public String home(Principal principal, Model model) {

        String username = principal == null
                ? null
                : principal.getName();

        var result = recommendationService.recommend(username);

        model.addAttribute("recommendedRecipes", result.recipes());
        model.addAttribute("personalizedRecommendation", result.personalized());
        model.addAttribute("recommendationTitle", result.title());
        model.addAttribute("recommendationDescription", result.description());

        return "index";
    }
}
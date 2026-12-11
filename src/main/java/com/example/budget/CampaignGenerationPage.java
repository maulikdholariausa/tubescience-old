package com.example.budget;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.stereotype.Controller;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
class CampaignGenerationPage {
    private static final String PATH = "/campaigns/generate";
    private static final String VIEW = "generate-campaigns";
    private final CampaignGenerator generator;

    CampaignGenerationPage(CampaignGenerator generator) {
        this.generator = generator;
    }

    @GetMapping(PATH)
    String form(@ModelAttribute("batch") GenerationForm batch) {
        return VIEW;
    }

    @PostMapping(PATH)
    String generate(@Valid @ModelAttribute("batch") GenerationForm batch, BindingResult errors,
                    RedirectAttributes redirect) {
        if (errors.hasErrors()) {
            return VIEW;
        }
        if (batch.maxBudget() < batch.minBudget()) {
            errors.rejectValue("maxBudget", "budget.range", "Maximum budget must be at least the minimum.");
            return VIEW;
        }
        try {
            var result = generator.generate(batch.startSuffix(), batch.minBudget(), batch.maxBudget(), batch.limit());
            redirect.addFlashAttribute("generation", result);
            return "redirect:" + PATH;
        } catch (CampaignGenerator.SuffixExhaustedException error) {
            errors.rejectValue("startSuffix", "suffix.exhausted",
                    "There are too few available IDs at this suffix. Start at a lower number.");
            return VIEW;
        }
    }

    record GenerationForm(
            @NotNull(message = "Enter a starting suffix.") @PositiveOrZero(message = "Use zero or higher.")
            Long startSuffix,
            @NotNull(message = "Enter a minimum budget.") @Positive(message = "Use at least one cent.")
            Long minBudget,
            @NotNull(message = "Enter a maximum budget.") @Positive(message = "Use at least one cent.")
            Long maxBudget,
            @NotNull(message = "Enter a campaign limit.") @Positive(message = "Use at least one campaign.")
            @Max(value = 1000, message = "Create up to 1,000 campaigns per batch.") Integer limit) {}
}

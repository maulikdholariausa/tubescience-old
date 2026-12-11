package com.example.budget;

import java.util.List;
import org.springframework.stereotype.Controller;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

@Controller
class Dashboard {
    private final CampaignRepository campaigns;
    private final ReservationRepository reservations;

    Dashboard(CampaignRepository campaigns, ReservationRepository reservations) {
        this.campaigns = campaigns;
        this.reservations = reservations;
    }

    @GetMapping("/")
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public String index(@RequestParam(name = "campaign_id", required = false) String campaignId, Model model) {
        var all = campaigns.findAll();
        List<Reservation> records = reservations.list(campaignId == null || campaignId.isEmpty() ? null : campaignId);
        model.addAttribute("campaigns", all);
        model.addAttribute("reservations", records);
        model.addAttribute("selected", campaignId);
        return "dashboard";
    }
}

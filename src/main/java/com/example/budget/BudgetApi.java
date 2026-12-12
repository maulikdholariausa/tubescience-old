package com.example.budget;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class BudgetApi {
    private final CampaignRepository campaigns;
    private final ReservationRepository reservations;
    private final ReservationService service;

    BudgetApi(CampaignRepository campaigns, ReservationRepository reservations, ReservationService service) {
        this.campaigns = campaigns;
        this.reservations = reservations;
        this.service = service;
    }

    @CrossOrigin(origins = {
            "http://localhost:${budget.demo.port-1}", "http://localhost:${budget.demo.port-2}",
            "http://127.0.0.1:${budget.demo.port-1}", "http://127.0.0.1:${budget.demo.port-2}"
    }, allowedHeaders = "Content-Type")
    @PostMapping("/reservations")
    Reservation reserve(@Valid @RequestBody ReserveRequest request) {
        return service.reserve(request);
    }

    @PostMapping("/reservations/{id}/capture")
    ReservationService.TransitionResult capture(@PathVariable @Pattern(regexp = ReserveRequest.ID_PATTERN) String id) {
        return service.capture(id);
    }

    @PostMapping("/reservations/{id}/release")
    ReservationService.TransitionResult release(@PathVariable @Pattern(regexp = ReserveRequest.ID_PATTERN) String id) {
        return service.release(id);
    }

    @GetMapping("/campaigns")
    List<Campaign> campaigns() {
        return campaigns.findAll();
    }

    @GetMapping("/campaigns/{id}")
    Campaign campaign(@PathVariable @Pattern(regexp = ReserveRequest.ID_PATTERN) String id) {
        return campaigns.find(id).orElseThrow(BudgetError::unknownCampaign);
    }

    @GetMapping("/reservations")
    List<Reservation> reservations(@RequestParam(name = "campaign_id", required = false)
                                   @Pattern(regexp = ReserveRequest.ID_PATTERN) String campaignId) {
        return reservations.list(campaignId);
    }

    @GetMapping("/reservations/{id}")
    Reservation reservation(@PathVariable @Pattern(regexp = ReserveRequest.ID_PATTERN) String id) {
        return reservations.find(id).orElseThrow(BudgetError::unknownReservation);
    }
}

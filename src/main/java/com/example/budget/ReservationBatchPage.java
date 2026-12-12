package com.example.budget;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
class ReservationBatchPage {
    private final int port1;
    private final int port2;

    ReservationBatchPage(@Value("${budget.demo.port-1}") int port1, @Value("${budget.demo.port-2}") int port2) {
        this.port1 = port1;
        this.port2 = port2;
    }

    @GetMapping("/reservations/random")
    String page(Model model) {
        model.addAttribute("port1", port1);
        model.addAttribute("port2", port2);
        return "random-reservations";
    }
}

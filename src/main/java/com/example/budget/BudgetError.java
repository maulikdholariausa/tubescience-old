package com.example.budget;

import org.springframework.http.HttpStatus;

final class BudgetError extends RuntimeException {
    final HttpStatus status;
    final String code;

    BudgetError(HttpStatus status, String code, String message) {
        super(message);
        this.status = status;
        this.code = code;
    }

    static BudgetError unknownCampaign() {
        return new BudgetError(HttpStatus.NOT_FOUND, "campaign_not_found", "Campaign does not exist.");
    }

    static BudgetError unknownReservation() {
        return new BudgetError(HttpStatus.NOT_FOUND, "reservation_not_found", "Reservation does not exist.");
    }
}

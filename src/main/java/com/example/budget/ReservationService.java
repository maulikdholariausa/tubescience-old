package com.example.budget;

import static com.example.budget.Reservation.State.*;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class ReservationService {
    private final CampaignRepository campaigns;
    private final ReservationRepository reservations;

    ReservationService(CampaignRepository campaigns, ReservationRepository reservations) {
        this.campaigns = campaigns;
        this.reservations = reservations;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Reservation reserve(ReserveRequest request) {
        String id = request.reservationId();
        Campaign campaign = campaigns.lock(request.campaignId()).orElseThrow(BudgetError::unknownCampaign);
        var existing = reservations.find(id);
        if (existing.isPresent()) {
            return replay(existing.get(), request);
        }

        boolean affordable = campaign.availableCents() >= request.amountCents();
        var result = new Reservation(id, campaign.id(), request.amountCents(),
                affordable ? RESERVED : DECLINED, affordable ? null : "insufficient_budget");
        if (reservations.insert(result) == 0) {
            // A competing insert committed on a different campaign. READ COMMITTED refreshes this read.
            return replay(reservations.find(id).orElseThrow(), request);
        }
        if (affordable) {
            requireOne(campaigns.reserve(campaign.id(), result.amountCents()));
        }
        return result;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TransitionResult capture(String id) {
        return transition(id, CAPTURED);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public TransitionResult release(String id) {
        return transition(id, RELEASED);
    }

    private TransitionResult transition(String id, Reservation.State target) {
        var initial = reservations.find(id).orElseThrow(BudgetError::unknownReservation);
        campaigns.lock(initial.campaignId()).orElseThrow(BudgetError::unknownCampaign);
        var current = reservations.lock(id).orElseThrow(BudgetError::unknownReservation);
        if (current.state() == target) {
            return new TransitionResult("already_" + target.value(), current);
        }
        if (current.state() != RESERVED) {
            throw new BudgetError(HttpStatus.CONFLICT, "invalid_transition",
                    "Only reserved reservations can change state.");
        }
        requireOne(campaigns.settle(current.campaignId(), current.amountCents(), target == CAPTURED));
        requireOne(reservations.transition(id, target));
        return new TransitionResult(target.value(),
                new Reservation(id, current.campaignId(), current.amountCents(), target, null));
    }

    private Reservation replay(Reservation record, ReserveRequest request) {
        if (!record.campaignId().equals(request.campaignId()) || record.amountCents() != request.amountCents()) {
            throw new BudgetError(HttpStatus.CONFLICT, "reservation_id_conflict",
                    "Reservation ID already belongs to different inputs.");
        }
        return record;
    }

    private void requireOne(int updated) {
        if (updated != 1) {
            throw new IllegalStateException("Financial update did not affect exactly one row");
        }
    }

    record TransitionResult(String result, Reservation reservation) {}
}

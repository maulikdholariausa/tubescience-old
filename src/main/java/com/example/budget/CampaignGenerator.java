package com.example.budget;

import java.util.concurrent.ThreadLocalRandom;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
class CampaignGenerator {
    private final CampaignRepository campaigns;

    CampaignGenerator(CampaignRepository campaigns) {
        this.campaigns = campaigns;
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, timeout = 30)
    public GenerationResult generate(long startSuffix, long minBudget, long maxBudget, int limit) {
        long suffix = startSuffix;
        long firstCreated = 0;
        int created = 0;
        long skipped = 0;
        while (true) {
            String id = "camp-" + suffix;
            // Shifting both bounds supports an inclusive maximum, even at Long.MAX_VALUE.
            long budget = ThreadLocalRandom.current().nextLong(minBudget - 1, maxBudget) + 1;
            if (campaigns.insertIfAbsent(id, "Campaign " + suffix, budget)) {
                if (created == 0) {
                    firstCreated = suffix;
                }
                if (++created == limit) {
                    return new GenerationResult(created, firstCreated, suffix, skipped);
                }
            } else {
                skipped++;
            }
            if (suffix == Long.MAX_VALUE) {
                throw new SuffixExhaustedException();
            }
            suffix++;
        }
    }

    record GenerationResult(int created, long firstSuffix, long lastSuffix, long skipped) {}

    static final class SuffixExhaustedException extends RuntimeException {}
}

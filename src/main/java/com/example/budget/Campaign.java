package com.example.budget;

public record Campaign(String id, String name, long budgetCents, long reservedCents, long spentCents,
                       long availableCents) {}

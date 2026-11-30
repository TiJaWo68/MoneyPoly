package de.in.mp.loans;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Normalized incoming bank credit transaction used for matching and booking
 * loan repayments from PDF statements or Open-Banking syncs.
 */
public record CreditTransaction(
        LocalDate bookingDate,
        BigDecimal amount,
        String senderIban,
        String senderName,
        String purpose,
        String externalId) {
}

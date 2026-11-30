package de.in.mp.importer;

import java.util.List;

import de.in.mp.loans.CreditTransaction;

/**
 * Extracts closing balances and optional credit transactions from the plain
 * text of a bank statement PDF.
 */
public interface BankStatementParser {

    /**
     * Whether this parser recognizes the statement layout.
     */
    boolean supports(String text);

    /**
     * All accounts contained in the statement. Never empty for supported text.
     *
     * @throws IllegalArgumentException if mandatory figures cannot be found
     */
    List<StatementEntry> parse(String text);

    /**
     * Extracts incoming credit transactions (positive amounts) from the statement,
     * if supported by this parser.
     */
    default List<CreditTransaction> parseCredits(String text) {
        return List.of();
    }
}

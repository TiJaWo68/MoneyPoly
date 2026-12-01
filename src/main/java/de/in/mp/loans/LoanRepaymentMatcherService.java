package de.in.mp.loans;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Matches incoming bank credit transactions against {@link LoanContract}
 * sender IBAN(s) and optional purpose patterns, and records idempotent
 * {@link LoanRepayment} entries.
 */
@Service
public class LoanRepaymentMatcherService {

    private final LoanContractRepository loanContractRepository;
    private final LoanRepaymentRepository loanRepaymentRepository;
    private final LoanRepaymentService loanRepaymentService;

    public LoanRepaymentMatcherService(
            LoanContractRepository loanContractRepository,
            LoanRepaymentRepository loanRepaymentRepository,
            LoanRepaymentService loanRepaymentService) {
        this.loanContractRepository = loanContractRepository;
        this.loanRepaymentRepository = loanRepaymentRepository;
        this.loanRepaymentService = loanRepaymentService;
    }

    @Transactional(readOnly = true)
    public List<LoanContract> findActiveContracts() {
        return loanContractRepository.findAll().stream()
                .filter(LoanContract::isActive)
                .toList();
    }

    public Optional<LoanContract> findUniqueMatch(CreditTransaction tx, List<LoanContract> activeContracts) {
        if (tx == null || tx.amount() == null || tx.amount().signum() <= 0 || tx.bookingDate() == null) {
            return Optional.empty();
        }
        String senderIban = normalizeIban(tx.senderIban());
        List<LoanContract> matches = activeContracts.stream()
                .filter(LoanContract::isActive)
                .filter(c -> !tx.bookingDate().isBefore(c.getStartDate()))
                .filter(c -> matchesContract(c, senderIban, tx))
                .toList();
        return matches.size() == 1 ? Optional.of(matches.get(0)) : Optional.empty();
    }

    private static boolean matchesContract(LoanContract contract, String senderIban, CreditTransaction tx) {
        Set<String> contractIbans = parseIbans(contract.getRepaymentIban());
        boolean hasIbanRule = !contractIbans.isEmpty();
        boolean hasPurposeRule = contract.getRepaymentPurposePattern() != null
                && !contract.getRepaymentPurposePattern().isBlank();
        if (!hasIbanRule && !hasPurposeRule) {
            return false;
        }
        if (senderIban != null && hasIbanRule && !contractIbans.contains(senderIban)) {
            return false;
        }
        if (senderIban == null && !hasPurposeRule) {
            return false;
        }
        return matchesPurpose(contract.getRepaymentPurposePattern(), tx);
    }

    @Transactional(readOnly = true)
    public boolean isAlreadyRecorded(UUID contractId, CreditTransaction tx) {
        if (contractId == null || tx == null) {
            return false;
        }
        if (loanRepaymentRepository.existsByLoanContractIdAndExternalFingerprint(
                contractId, buildFingerprint(tx))) {
            return true;
        }
        return tx.bookingDate() != null
                && tx.amount() != null
                && loanRepaymentRepository.existsByLoanContractIdAndRepaymentDateAndPrincipalAmount(
                        contractId, tx.bookingDate(), tx.amount().setScale(2, RoundingMode.HALF_UP));
    }

    @Transactional
    public boolean recordMatchedRepayment(LoanContract contract, CreditTransaction tx, String sourceLabel) {
        if (contract == null || tx == null || tx.amount() == null || tx.amount().signum() <= 0) {
            return false;
        }
        if (contract.getDebtorIds().isEmpty()) {
            throw new IllegalStateException("Contract '" + contract.getDesignation() + "' has no debtor assigned");
        }
        if (isAlreadyRecorded(contract.getId(), tx)) {
            return false;
        }
        String fingerprint = buildFingerprint(tx);

        LoanRepayment repayment = new LoanRepayment();
        repayment.setLoanContractId(contract.getId());
        repayment.setPayerId(contract.getDebtorIds().iterator().next());
        repayment.setRepaymentDate(tx.bookingDate());
        repayment.setPrincipalAmount(tx.amount().setScale(2, RoundingMode.HALF_UP));
        repayment.setInterestAmount(BigDecimal.ZERO);
        repayment.setPaymentMethod(PaymentMethod.BANK_TRANSFER);
        repayment.setExternalFingerprint(fingerprint);
        repayment.setNotes(buildNotes(sourceLabel, tx));
        loanRepaymentService.record(repayment);
        return true;
    }

    public static String buildFingerprint(CreditTransaction tx) {
        if (tx.externalId() != null && !tx.externalId().isBlank()) {
            return "EXT|" + tx.externalId().trim();
        }
        String datePart = tx.bookingDate() == null ? "" : tx.bookingDate().toString();
        String amountPart = tx.amount() == null
                ? "0.00"
                : tx.amount().setScale(2, RoundingMode.HALF_UP).toPlainString();
        String ibanPart = normalizeIban(tx.senderIban());
        String purposePart = tx.purpose() == null
                ? ""
                : tx.purpose().trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        if (purposePart.length() > 120) {
            purposePart = purposePart.substring(0, 120);
        }
        return datePart + "|" + amountPart + "|" + (ibanPart == null ? "" : ibanPart) + "|" + purposePart;
    }

    public static String normalizeIban(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String cleaned = raw.replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        return cleaned.isEmpty() ? null : cleaned;
    }

    public static Set<String> parseIbans(String raw) {
        if (raw == null || raw.isBlank()) {
            return Set.of();
        }
        return Arrays.stream(raw.split("[,;\\r\\n]+"))
                .map(LoanRepaymentMatcherService::normalizeIban)
                .filter(s -> s != null && !s.isBlank())
                .collect(Collectors.toSet());
    }

    private static boolean matchesPurpose(String pattern, CreditTransaction tx) {
        if (pattern == null || pattern.isBlank()) {
            return true;
        }
        String combined = ((tx.senderName() == null ? "" : tx.senderName()) + " "
                + (tx.purpose() == null ? "" : tx.purpose())).trim();
        if (combined.isEmpty()) {
            return false;
        }
        try {
            return Pattern.compile(pattern.trim(), Pattern.CASE_INSENSITIVE).matcher(combined).find();
        } catch (PatternSyntaxException ex) {
            return combined.toLowerCase(Locale.ROOT).contains(pattern.trim().toLowerCase(Locale.ROOT));
        }
    }

    private static String buildNotes(String sourceLabel, CreditTransaction tx) {
        StringBuilder sb = new StringBuilder();
        if (sourceLabel != null && !sourceLabel.isBlank()) {
            sb.append(sourceLabel.trim());
        }
        String detail = tx.purpose() != null && !tx.purpose().isBlank()
                ? tx.purpose().trim()
                : (tx.senderName() != null ? tx.senderName().trim() : "");
        if (!detail.isEmpty()) {
            if (!sb.isEmpty()) {
                sb.append(": ");
            }
            sb.append(detail);
        }
        String text = sb.toString();
        return text.length() > 255 ? text.substring(0, 252) + "..." : text;
    }
}

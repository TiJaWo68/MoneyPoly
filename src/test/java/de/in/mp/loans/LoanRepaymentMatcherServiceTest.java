package de.in.mp.loans;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class LoanRepaymentMatcherServiceTest {

    private LoanContractRepository contractRepository;
    private LoanRepaymentRepository repaymentRepository;
    private LoanRepaymentService repaymentService;
    private LoanRepaymentMatcherService matcherService;

    @BeforeEach
    void setUp() {
        contractRepository = mock(LoanContractRepository.class);
        repaymentRepository = mock(LoanRepaymentRepository.class);
        repaymentService = mock(LoanRepaymentService.class);
        matcherService = new LoanRepaymentMatcherService(
                contractRepository, repaymentRepository, repaymentService);
    }

    @Test
    void matchesUniqueContractByNormalizedSenderIbanAndPurpose() {
        LoanContract carLoan = contract("Auto", "DE11 2222 3333 4444 5555 66, DE99 0000 0000 0000 0000 01", "Auto|Tilgung");
        LoanContract houseLoan = contract("Haus", "DE11222233334444555566", "Haus");

        CreditTransaction tx = new CreditTransaction(
                LocalDate.of(2026, 11, 20),
                new BigDecimal("350.00"),
                "de11222233334444555566",
                "Max Mustermann",
                "Monatliche Tilgung Auto",
                "ext-1");

        assertThat(matcherService.findUniqueMatch(tx, List.of(carLoan, houseLoan)))
                .contains(carLoan);
    }

    @Test
    void matchesByPurposeAndSenderNameWhenSenderIbanIsMissingInPdf() {
        LoanContract carLoan = contract("Auto", null, "Mustermann|Auto Anzahlung");
        LoanContract otherLoan = contract("Sonstiges", null, "Miete");

        CreditTransaction tx = new CreditTransaction(
                LocalDate.of(2026, 10, 2),
                new BigDecimal("5000.00"),
                null,
                null,
                "GUTSCHRIFT Max und Erika Mustermann Auto Anzahlung",
                null);

        assertThat(matcherService.findUniqueMatch(tx, List.of(carLoan, otherLoan)))
                .contains(carLoan);
    }

    @Test
    void returnsEmptyWhenMatchIsAmbiguous() {
        LoanContract loanA = contract("A", "DE11222233334444555566", null);
        LoanContract loanB = contract("B", "DE11222233334444555566", null);

        CreditTransaction tx = new CreditTransaction(
                LocalDate.of(2026, 11, 20),
                new BigDecimal("200.00"),
                "DE11222233334444555566",
                "Max",
                "Rate",
                null);

        assertThat(matcherService.findUniqueMatch(tx, List.of(loanA, loanB))).isEmpty();
    }

    @Test
    void recordsRepaymentOnceAndSkipsDuplicateFingerprint() {
        LoanContract contract = contract("Auto", "DE11222233334444555566", null);
        CreditTransaction tx = new CreditTransaction(
                LocalDate.of(2026, 11, 20),
                new BigDecimal("350.00"),
                "DE11222233334444555566",
                "Max",
                "Tilgung November",
                null);
        String expectedFp = LoanRepaymentMatcherService.buildFingerprint(tx);

        when(repaymentRepository.existsByLoanContractIdAndExternalFingerprint(contract.getId(), expectedFp))
                .thenReturn(false)
                .thenReturn(true);

        boolean first = matcherService.recordMatchedRepayment(contract, tx, "PDF: C24.pdf");
        boolean second = matcherService.recordMatchedRepayment(contract, tx, "PDF: C24.pdf");

        assertThat(first).isTrue();
        assertThat(second).isFalse();

        ArgumentCaptor<LoanRepayment> captor = ArgumentCaptor.forClass(LoanRepayment.class);
        verify(repaymentService).record(captor.capture());
        LoanRepayment saved = captor.getValue();
        assertThat(saved.getLoanContractId()).isEqualTo(contract.getId());
        assertThat(saved.getPrincipalAmount()).isEqualByComparingTo("350.00");
        assertThat(saved.getInterestAmount()).isEqualByComparingTo("0.00");
        assertThat(saved.getPaymentMethod()).isEqualTo(PaymentMethod.BANK_TRANSFER);
        assertThat(saved.getExternalFingerprint()).isEqualTo(expectedFp);
        assertThat(saved.getNotes()).contains("PDF: C24.pdf").contains("Tilgung November");
    }

    @Test
    void skipsWhenCreditIsZeroOrNegative() {
        LoanContract contract = contract("Auto", "DE11222233334444555566", null);
        CreditTransaction debit = new CreditTransaction(
                LocalDate.of(2026, 11, 20), new BigDecimal("-50.00"), "DE11222233334444555566", null, "Test", null);

        assertThat(matcherService.findUniqueMatch(debit, List.of(contract))).isEmpty();
        assertThat(matcherService.recordMatchedRepayment(contract, debit, "PDF")).isFalse();
        verify(repaymentService, never()).record(any());
    }

    @Test
    void detectsExistingManualRepaymentByDateAndPrincipalAmount() {
        LoanContract contract = contract("ID4", null, "ID4");
        CreditTransaction tx = new CreditTransaction(
                LocalDate.of(2026, 11, 4), new BigDecimal("5000.00"), null, null, "ID4 Tilgung", null);

        when(repaymentRepository.existsByLoanContractIdAndExternalFingerprint(
                contract.getId(), LoanRepaymentMatcherService.buildFingerprint(tx)))
                .thenReturn(false);
        when(repaymentRepository.existsByLoanContractIdAndRepaymentDateAndPrincipalAmount(
                contract.getId(), LocalDate.of(2026, 11, 4), new BigDecimal("5000.00")))
                .thenReturn(true);

        assertThat(matcherService.isAlreadyRecorded(contract.getId(), tx)).isTrue();
        assertThat(matcherService.recordMatchedRepayment(contract, tx, "PDF")).isFalse();
        verify(repaymentService, never()).record(any());
    }

    private static LoanContract contract(String name, String iban, String purposePattern) {
        LoanContract c = new LoanContract();
        c.setId(UUID.randomUUID());
        c.setHouseholdId(UUID.randomUUID());
        c.setDesignation(name);
        c.setOriginalAmount(new BigDecimal("10000.00"));
        c.setStartDate(LocalDate.of(2026, 1, 1));
        c.setActive(true);
        c.setDebtorIds(Set.of(UUID.randomUUID()));
        c.setRepaymentIban(iban);
        c.setRepaymentPurposePattern(purposePattern);
        return c;
    }
}

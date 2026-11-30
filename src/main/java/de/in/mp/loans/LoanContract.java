package de.in.mp.loans;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;

/**
 * A private loan agreement (e.g. car, house, PV system).
 * <p>
 * Private loans are not necessarily family-internal and may involve several
 * joint debtors. Monetary values use {@link BigDecimal} mapped to
 * {@code NUMERIC(12, 2)}.
 */
@Entity
@Table(name = "loan_contract")
public class LoanContract {

    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;

    @Column(name = "household_id", nullable = false)
    private UUID householdId;

    @Column(name = "designation", nullable = false, length = 80)
    private String designation;

    @Column(name = "original_amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal originalAmount;

    @Column(name = "initial_repaid", nullable = false, precision = 12, scale = 2)
    private BigDecimal initialRepaid = BigDecimal.ZERO;

    @Column(name = "annual_interest_rate", nullable = false, precision = 8, scale = 4)
    private BigDecimal annualInterestRate = BigDecimal.ZERO;

    @Column(name = "start_date", nullable = false)
    private LocalDate startDate;

    @Column(name = "is_active", nullable = false)
    private boolean active = true;

    @Column(name = "notes", length = 255)
    private String notes;

    @Column(name = "repayment_iban", length = 255)
    private String repaymentIban;

    @Column(name = "repayment_purpose_pattern", length = 255)
    private String repaymentPurposePattern;

    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "loan_contract_person", joinColumns = @JoinColumn(name = "loan_contract_id"))
    @Column(name = "person_id", nullable = false)
    private Set<UUID> debtorIds = new HashSet<>();

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public UUID getHouseholdId() {
        return householdId;
    }

    public void setHouseholdId(UUID householdId) {
        this.householdId = householdId;
    }

    public String getDesignation() {
        return designation;
    }

    public void setDesignation(String designation) {
        this.designation = designation;
    }

    public BigDecimal getOriginalAmount() {
        return originalAmount;
    }

    public void setOriginalAmount(BigDecimal originalAmount) {
        this.originalAmount = originalAmount;
    }

    public BigDecimal getInitialRepaid() {
        return initialRepaid;
    }

    public void setInitialRepaid(BigDecimal initialRepaid) {
        this.initialRepaid = initialRepaid;
    }

    public BigDecimal getAnnualInterestRate() {
        return annualInterestRate;
    }

    public void setAnnualInterestRate(BigDecimal annualInterestRate) {
        this.annualInterestRate = annualInterestRate;
    }

    public LocalDate getStartDate() {
        return startDate;
    }

    public void setStartDate(LocalDate startDate) {
        this.startDate = startDate;
    }

    public boolean isActive() {
        return active;
    }

    public void setActive(boolean active) {
        this.active = active;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public Set<UUID> getDebtorIds() {
        return debtorIds;
    }

    public void setDebtorIds(Set<UUID> debtorIds) {
        this.debtorIds = debtorIds;
    }

    public String getRepaymentIban() {
        return repaymentIban;
    }

    public void setRepaymentIban(String repaymentIban) {
        this.repaymentIban = repaymentIban;
    }

    public String getRepaymentPurposePattern() {
        return repaymentPurposePattern;
    }

    public void setRepaymentPurposePattern(String repaymentPurposePattern) {
        this.repaymentPurposePattern = repaymentPurposePattern;
    }
}

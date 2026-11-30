ALTER TABLE loan_contract ADD COLUMN repayment_iban VARCHAR(255);
ALTER TABLE loan_contract ADD COLUMN repayment_purpose_pattern VARCHAR(255);
ALTER TABLE loan_repayment ADD COLUMN external_fingerprint VARCHAR(255);

CREATE UNIQUE INDEX uq_loan_repayment_fingerprint
    ON loan_repayment (loan_contract_id, external_fingerprint)
    WHERE external_fingerprint IS NOT NULL;

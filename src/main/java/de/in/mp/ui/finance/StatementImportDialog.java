package de.in.mp.ui.finance;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.combobox.ComboBox;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.grid.ColumnTextAlign;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.grid.GridVariant;
import com.vaadin.flow.component.html.H4;
import com.vaadin.flow.component.html.Paragraph;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.notification.NotificationVariant;
import com.vaadin.flow.component.orderedlayout.FlexComponent.JustifyContentMode;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.upload.Upload;
import com.vaadin.flow.data.renderer.ComponentRenderer;

import de.in.mp.finance.Account;
import de.in.mp.finance.AccountService;
import de.in.mp.finance.AccountType;
import de.in.mp.i18n.DateFormatter;
import de.in.mp.i18n.MoneyFormatter;
import de.in.mp.importer.StatementEntry;
import de.in.mp.importer.StatementImportService;
import de.in.mp.importer.StatementImportService.CreditAssignment;
import de.in.mp.importer.StatementImportService.CreditMatch;
import de.in.mp.importer.StatementImportService.ImportSummary;
import de.in.mp.importer.StatementImportService.StatementAnalysis;
import de.in.mp.importer.StatementImportService.StatementAssignment;
import de.in.mp.importer.StatementMatch;
import de.in.mp.loans.CreditTransaction;
import de.in.mp.loans.LoanContract;

/**
 * Upload of one or more bank statement PDFs with a preview of all detected
 * accounts. Unresolved entries are assigned by the user; the assignment is
 * remembered for future imports of the same statement type.
 */
public class StatementImportDialog extends Dialog {

    private static final String PDF_MIME_TYPE = "application/pdf";
    private static final int MAX_FILES = 24;

    private final StatementImportService importService;
    private final AccountService accountService;

    private final Upload upload;
    private final Grid<PreviewRow> grid = new Grid<>();
    private final H4 creditsTitle = new H4();
    private final Grid<CreditPreviewRow> creditGrid = new Grid<>();
    private final Button importButton = new Button();
    private final Map<String, ByteArrayOutputStream> buffers = new HashMap<>();
    private final List<PreviewRow> rows = new ArrayList<>();
    private final List<CreditPreviewRow> creditRows = new ArrayList<>();

    private List<Account> selectableAccounts = List.of();
    private List<LoanContract> selectableContracts = List.of();
    private Map<UUID, Account> accountsById = Map.of();
    private Map<UUID, LoanContract> contractsById = Map.of();
    private Runnable onImported;

    public StatementImportDialog(StatementImportService importService, AccountService accountService) {
        this.importService = importService;
        this.accountService = accountService;

        setHeaderTitle(getTranslation("finance.statement.title"));
        setWidth("1200px");
        setMaxWidth("96vw");
        setMaxHeight("92vh");

        upload = new Upload(this::receiveUpload);
        upload.setAcceptedFileTypes(".pdf", PDF_MIME_TYPE);
        upload.setMaxFiles(MAX_FILES);
        upload.setUploadButton(new Button(getTranslation("finance.statement.upload.button")));
        upload.setDropLabel(new Span(getTranslation("finance.statement.upload.drop")));
        upload.setWidthFull();
        upload.addSucceededListener(event -> analyze(event.getFileName()));

        configureGrid();
        configureCreditGrid();

        creditsTitle.setText(getTranslation("finance.statement.credits.title"));
        creditsTitle.setVisible(false);
        creditGrid.setVisible(false);

        importButton.setText(getTranslation("finance.statement.button.import"));
        importButton.addThemeVariants(ButtonVariant.LUMO_PRIMARY);
        importButton.addClickListener(event -> executeImport());
        Button cancelButton = new Button(getTranslation("finance.editor.button.cancel"), event -> close());

        HorizontalLayout actions = new HorizontalLayout(cancelButton, importButton);
        actions.setWidthFull();
        actions.setJustifyContentMode(JustifyContentMode.END);

        VerticalLayout layout = new VerticalLayout(
                new Paragraph(getTranslation("finance.statement.description")),
                upload, grid, creditsTitle, creditGrid, actions);
        layout.setPadding(false);
        add(layout);
        setCloseOnEsc(true);
        setCloseOnOutsideClick(false);
    }

    public void openForImport(Runnable onImported) {
        this.onImported = onImported;
        List<Account> all = accountService.findAll();
        accountsById = AccountLabels.byId(all);
        selectableAccounts = AccountLabels.matrixOrder(all, accountsById).stream()
                .filter(account -> account.getAccountType() != AccountType.INSTITUTION)
                .toList();
        selectableContracts = importService.findSelectableLoanContracts();
        contractsById = new HashMap<>();
        for (LoanContract c : selectableContracts) {
            contractsById.put(c.getId(), c);
        }
        buffers.clear();
        rows.clear();
        creditRows.clear();
        grid.setItems(rows);
        creditGrid.setItems(creditRows);
        creditsTitle.setVisible(false);
        creditGrid.setVisible(false);
        upload.clearFileList();
        updateImportButton();
        open();
    }

    private ByteArrayOutputStream receiveUpload(String fileName, String mimeType) {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        buffers.put(fileName, buffer);
        return buffer;
    }

    private void analyze(String fileName) {
        ByteArrayOutputStream buffer = buffers.remove(fileName);
        if (buffer == null) {
            return;
        }
        rows.removeIf(row -> row.match.fileName().equals(fileName));
        creditRows.removeIf(row -> row.match.fileName().equals(fileName));
        try {
            StatementAnalysis analysis = importService.analyzeWithCredits(fileName, buffer.toByteArray());
            for (StatementMatch match : analysis.accountMatches()) {
                rows.add(new PreviewRow(match));
            }
            for (CreditMatch creditMatch : analysis.creditMatches()) {
                creditRows.add(new CreditPreviewRow(creditMatch));
            }
        } catch (IllegalArgumentException exception) {
            Notification notification = Notification.show(
                    getTranslation("finance.statement.error.unsupported", fileName), 6000,
                    Notification.Position.MIDDLE);
            notification.addThemeVariants(NotificationVariant.LUMO_ERROR);
        }
        grid.setItems(rows);
        creditGrid.setItems(creditRows);
        boolean hasCredits = !creditRows.isEmpty();
        creditsTitle.setVisible(hasCredits);
        creditGrid.setVisible(hasCredits);
        updateImportButton();
    }

    private void configureGrid() {
        grid.addColumn(row -> row.match.fileName())
                .setHeader(getTranslation("finance.statement.column.file"))
                .setAutoWidth(true).setFlexGrow(0);
        grid.addColumn(row -> row.entry().bank() + " – " + row.entry().accountLabel())
                .setHeader(getTranslation("finance.statement.column.account"))
                .setAutoWidth(true);
        grid.addColumn(row -> identifier(row.entry()))
                .setHeader(getTranslation("finance.grid.column.account-number"))
                .setAutoWidth(true);
        grid.addColumn(row -> DateFormatter.format(row.entry().closingDate(), locale()))
                .setHeader(getTranslation("finance.balance.field.date"))
                .setAutoWidth(true);
        grid.addColumn(row -> formatMoney(row.entry().closingBalance()))
                .setHeader(getTranslation("finance.grid.column.balance"))
                .setTextAlign(ColumnTextAlign.END).setAutoWidth(true);
        grid.addColumn(row -> formatMoney(row.entry().inflow()))
                .setHeader(getTranslation("finance.balance.column.inflow"))
                .setTextAlign(ColumnTextAlign.END).setAutoWidth(true);
        grid.addColumn(row -> formatMoney(row.entry().outflow()))
                .setHeader(getTranslation("finance.balance.column.outflow"))
                .setTextAlign(ColumnTextAlign.END).setAutoWidth(true);
        grid.addColumn(new ComponentRenderer<>(this::renderTarget))
                .setHeader(getTranslation("finance.statement.column.target"))
                .setWidth("260px").setFlexGrow(1);
        grid.addThemeVariants(GridVariant.LUMO_ROW_STRIPES, GridVariant.LUMO_COMPACT);
        grid.setAllRowsVisible(true);
    }

    private ComboBox<Account> renderTarget(PreviewRow row) {
        ComboBox<Account> target = new ComboBox<>();
        target.setItems(selectableAccounts);
        target.setItemLabelGenerator(account -> AccountLabels.qualifiedName(
                account, accountsById, type -> getTranslation("finance.account.type." + type.name())));
        target.setPlaceholder(getTranslation("finance.statement.placeholder.choose"));
        target.setClearButtonVisible(true);
        target.setWidthFull();
        if (row.accountId != null) {
            target.setValue(accountsById.get(row.accountId));
        }
        updateTargetHelper(target, row);
        target.addValueChangeListener(event -> {
            row.accountId = event.getValue() == null ? null : event.getValue().getId();
            updateTargetHelper(target, row);
            updateImportButton();
        });
        return target;
    }

    private void updateTargetHelper(ComboBox<Account> target, PreviewRow row) {
        Account selected = row.accountId == null ? null : accountsById.get(row.accountId);
        if (selected != null && selected.getAccountType() == AccountType.INVESTMENT
                && row.entry().suggestedType() != AccountType.INVESTMENT) {
            target.setHelperText(getTranslation("finance.statement.warn.cash-to-depot"));
        } else {
            target.setHelperText(getTranslation("finance.statement.match." + row.match.source().name()));
        }
    }

    private void updateImportButton() {
        boolean hasAccount = rows.stream().anyMatch(row -> row.accountId != null);
        boolean hasCredit = creditRows.stream().anyMatch(row -> row.selected && row.loanContractId != null);
        importButton.setEnabled(hasAccount || hasCredit);
    }

    private void configureCreditGrid() {
        creditGrid.addColumn(new ComponentRenderer<>(row -> {
            Checkbox cb = new Checkbox(row.selected);
            cb.setEnabled(!row.match.alreadyRecorded());
            cb.addValueChangeListener(e -> {
                row.selected = Boolean.TRUE.equals(e.getValue());
                updateImportButton();
            });
            return cb;
        })).setHeader(getTranslation("finance.statement.credits.column.apply")).setAutoWidth(true).setFlexGrow(0);

        creditGrid.addColumn(row -> DateFormatter.format(row.tx().bookingDate(), locale()))
                .setHeader(getTranslation("finance.balance.field.date"))
                .setAutoWidth(true);
        creditGrid.addColumn(row -> formatMoney(row.tx().amount()))
                .setHeader(getTranslation("finance.statement.credits.column.amount"))
                .setTextAlign(ColumnTextAlign.END).setAutoWidth(true);
        creditGrid.addColumn(row -> row.tx().senderIban() != null ? row.tx().senderIban() : "—")
                .setHeader(getTranslation("finance.statement.credits.column.iban"))
                .setAutoWidth(true);
        creditGrid.addColumn(row -> row.tx().purpose() != null ? row.tx().purpose() : "")
                .setHeader(getTranslation("finance.statement.credits.column.purpose"))
                .setFlexGrow(1);
        creditGrid.addColumn(new ComponentRenderer<>(row -> {
            ComboBox<LoanContract> box = new ComboBox<>();
            box.setItems(selectableContracts);
            box.setItemLabelGenerator(LoanContract::getDesignation);
            box.setPlaceholder(getTranslation("finance.statement.credits.placeholder"));
            box.setClearButtonVisible(true);
            box.setWidthFull();
            if (row.loanContractId != null) {
                box.setValue(contractsById.get(row.loanContractId));
            }
            if (row.match.alreadyRecorded()) {
                box.setEnabled(false);
                box.setHelperText(getTranslation("finance.statement.credits.already-recorded"));
            } else if (row.match.matchedContract() != null) {
                box.setHelperText(getTranslation("finance.statement.credits.auto-matched"));
            }
            box.addValueChangeListener(e -> {
                row.loanContractId = e.getValue() == null ? null : e.getValue().getId();
                if (row.loanContractId != null && !row.match.alreadyRecorded()) {
                    row.selected = true;
                    creditGrid.getDataProvider().refreshItem(row);
                }
                updateImportButton();
            });
            return box;
        })).setHeader(getTranslation("finance.statement.credits.column.contract")).setWidth("250px");

        creditGrid.addThemeVariants(GridVariant.LUMO_ROW_STRIPES, GridVariant.LUMO_COMPACT);
        creditGrid.setAllRowsVisible(true);
    }

    private void executeImport() {
        List<StatementAssignment> assignments = rows.stream()
                .filter(row -> row.accountId != null)
                .map(row -> new StatementAssignment(row.match.fileName(), row.entry(), row.accountId))
                .toList();
        List<CreditAssignment> creditAssignments = creditRows.stream()
                .filter(row -> row.selected && row.loanContractId != null && !row.match.alreadyRecorded())
                .map(row -> new CreditAssignment(row.match.fileName(), row.tx(), row.loanContractId))
                .toList();
        try {
            ImportSummary summary = importService.applyWithCredits(assignments, creditAssignments);
            long skipped = rows.size() - assignments.size();
            String msg = summary.repaymentsRecorded() > 0
                    ? getTranslation("finance.statement.notification.imported-with-repayments",
                            summary.snapshotsRecorded(), skipped, summary.repaymentsRecorded())
                    : getTranslation("finance.statement.notification.imported", summary.snapshotsRecorded(), skipped);
            Notification notification = Notification.show(msg, 5000, Notification.Position.BOTTOM_START);
            notification.addThemeVariants(NotificationVariant.LUMO_SUCCESS);
            close();
            if (onImported != null) {
                onImported.run();
            }
        } catch (RuntimeException exception) {
            Notification.show(getTranslation("finance.notification.error", exception.getMessage()), 6000,
                    Notification.Position.MIDDLE);
        }
    }

    private static String identifier(StatementEntry entry) {
        if (entry.iban() != null) {
            return entry.iban();
        }
        if (entry.accountNumber() != null) {
            return entry.accountNumber();
        }
        return entry.accountHolder() == null ? "" : entry.accountHolder();
    }

    private static String formatMoney(BigDecimal amount) {
        return amount == null ? "" : MoneyFormatter.format(amount, locale());
    }

    private static Locale locale() {
        return UI.getCurrent() != null ? UI.getCurrent().getLocale() : Locale.GERMANY;
    }

    /**
     * Preview line with the user-editable target account.
     */
    private static final class PreviewRow {
        private final StatementMatch match;
        private UUID accountId;

        private PreviewRow(StatementMatch match) {
            this.match = match;
            this.accountId = match.resolved() ? match.account().getId() : null;
        }

        private StatementEntry entry() {
            return match.entry();
        }
    }

    private static final class CreditPreviewRow {
        private final CreditMatch match;
        private UUID loanContractId;
        private boolean selected;

        private CreditPreviewRow(CreditMatch match) {
            this.match = match;
            this.loanContractId = match.matchedContract() != null ? match.matchedContract().getId() : null;
            this.selected = match.matchedContract() != null && !match.alreadyRecorded();
        }

        private CreditTransaction tx() {
            return match.transaction();
        }
    }
}

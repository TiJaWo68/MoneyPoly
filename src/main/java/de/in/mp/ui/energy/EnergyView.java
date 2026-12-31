package de.in.mp.ui.energy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.vaadin.flow.component.Component;
import com.vaadin.flow.component.UI;
import com.vaadin.flow.component.button.Button;
import com.vaadin.flow.component.button.ButtonVariant;
import com.vaadin.flow.component.checkbox.Checkbox;
import com.vaadin.flow.component.combobox.ComboBox;
import com.vaadin.flow.component.dialog.Dialog;
import com.vaadin.flow.component.grid.ColumnTextAlign;
import com.vaadin.flow.component.grid.Grid;
import com.vaadin.flow.component.grid.GridSortOrder;
import com.vaadin.flow.component.grid.GridVariant;
import com.vaadin.flow.component.grid.HeaderRow;
import com.vaadin.flow.data.provider.SortDirection;
import com.vaadin.flow.component.html.H3;
import com.vaadin.flow.component.html.Image;
import com.vaadin.flow.component.html.Paragraph;
import com.vaadin.flow.component.html.Span;
import com.vaadin.flow.component.icon.VaadinIcon;
import com.vaadin.flow.component.notification.Notification;
import com.vaadin.flow.component.orderedlayout.FlexComponent.Alignment;
import com.vaadin.flow.component.orderedlayout.HorizontalLayout;
import com.vaadin.flow.component.orderedlayout.VerticalLayout;
import com.vaadin.flow.component.progressbar.ProgressBar;
import com.vaadin.flow.component.tabs.Tab;
import com.vaadin.flow.component.tabs.Tabs;
import com.vaadin.flow.data.renderer.ComponentRenderer;
import com.vaadin.flow.router.BeforeEnterEvent;
import com.vaadin.flow.router.BeforeEnterObserver;
import com.vaadin.flow.router.HasDynamicTitle;
import com.vaadin.flow.router.Route;
import com.vaadin.flow.theme.lumo.LumoUtility;

import de.in.mp.admin.AppSettingService;
import de.in.mp.energy.AssetAmortizationSummary;
import de.in.mp.energy.EnergyAmortizationService;
import de.in.mp.energy.EnergyAsset;
import de.in.mp.energy.EnergyAssetService;
import de.in.mp.energy.EnergyDateRow;
import de.in.mp.energy.EnergyHouse;
import de.in.mp.energy.EnergyHouseService;
import de.in.mp.energy.EnergyTariff;
import de.in.mp.energy.EnergyTariffService;
import de.in.mp.energy.MeterReadingPhoto;
import de.in.mp.energy.MeterReadingPhotoService;
import de.in.mp.energy.bill.UtilityBillVerificationService;
import de.in.mp.energy.sync.EnergyDataSource;
import de.in.mp.energy.sync.EnergyDeviceModels.EnergySyncSummary;
import de.in.mp.energy.sync.EnergySyncService;
import de.in.mp.energy.Meter;
import de.in.mp.energy.MeterReading;
import de.in.mp.energy.MeterReadingService;
import de.in.mp.energy.MeterService;
import de.in.mp.energy.MeterType;
import de.in.mp.energy.vision.VisionMeterClient;
import de.in.mp.i18n.MoneyFormatter;
import de.in.mp.ui.ActionMenu;
import de.in.mp.ui.GridActionButton;
import de.in.mp.ui.ResponsiveStyles;
import de.in.mp.ui.layout.MainLayout;
import jakarta.annotation.security.PermitAll;

/**
 * Main view for the Energy & Meters module ({@code /energy}):
 * <ul>
 *   <li>Spreadsheet-like overview of all meter readings by date with one-click
 *       batch row entry ("Neue Zeile / Ablesung erfassen").</li>
 *   <li>Dynamic ROI & amortization cockpit for PV systems and wallbox
 *       investments, automatically recalculated whenever readings change.</li>
 *   <li>Master data configuration for meters and time-bounded tariffs.</li>
 * </ul>
 */
@Route(value = "energy", layout = MainLayout.class)
@PermitAll
public class EnergyView extends VerticalLayout implements HasDynamicTitle, BeforeEnterObserver {

    private static final DateTimeFormatter DATE_FORMAT = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final EnergyAssetService assetService;
    private final MeterService meterService;
    private final MeterReadingService readingService;
    private final EnergyTariffService tariffService;
    private final EnergyAmortizationService amortizationService;
    private final AppSettingService appSettingService;
    private final MeterReadingPhotoService photoService;

    private final BatchMeterReadingDialog batchReadingDialog;
    private final PhotoReadingImportDialog photoImportDialog;
    private final EnergyAssetEditorDialog assetEditorDialog;
    private final MeterEditorDialog meterEditorDialog;
    private final EnergyTariffEditorDialog tariffEditorDialog;
    private final UtilityBillCheckDialog billCheckDialog;

    private final Span totalInvestmentValue = new Span();
    private final Span totalAmortizedValue = new Span();
    private final Span remainingCostValue = new Span();
    private final Span activeMetersValue = new Span();

    private Grid<EnergyDateRow> readingsGrid = new Grid<>(EnergyDateRow.class, false);
    private final Grid<AssetAmortizationSummary> amortizationGrid = new Grid<>(AssetAmortizationSummary.class, false);
    private final Grid<Meter> metersGrid = new Grid<>(Meter.class, false);
    private final Grid<EnergyTariff> tariffsGrid = new Grid<>(EnergyTariff.class, false);
    private final Grid<EnergyDataSource> dataSourcesGrid = new Grid<>(EnergyDataSource.class, false);

    private final Tabs tabBar = new Tabs();
    private final Tab readingsTab;
    private final Tab amortizationTab;
    private final Tab masterDataTab;
    private final VerticalLayout tabContent = new VerticalLayout();
    private final ActionMenu actionMenu;
    private final HorizontalLayout headerLayout;
    private final ComboBox<EnergyHouse> houseSelector = new ComboBox<>();
    private final EnergyHouseService houseService;
    private final EnergyHouseDialog houseDialog;
    private final EnergySyncService energySyncService;
    private final EnergyDataSourceDialog dataSourceDialog;
    private final HorizontalLayout kpiRow;

    private boolean kpisVisible = true;
    private boolean monthEndOnly = false;
    private boolean showExpiredTariffs;
    private List<EnergyHouse> accessibleHouses = List.of();
    private UUID selectedHouseId;
    private Map<UUID, String> assetNamesById = Map.of();
    private Map<UUID, Meter> metersById = Map.of();
    private Map<UUID, BigDecimal> averageDeltasByMeter = Map.of();
    private Set<UUID> archivedPhotoReadingIds = Set.of();
    private List<String> configuredMeterSignature;
    private HeaderRow groupHeaderRow;

    public EnergyView(
            EnergyAssetService assetService,
            MeterService meterService,
            MeterReadingService readingService,
            EnergyTariffService tariffService,
            EnergyAmortizationService amortizationService) {
        this(assetService, meterService, readingService, tariffService, amortizationService,
                null, null, null, null, null, null);
    }

    public EnergyView(
            EnergyAssetService assetService,
            MeterService meterService,
            MeterReadingService readingService,
            EnergyTariffService tariffService,
            EnergyAmortizationService amortizationService,
            AppSettingService appSettingService,
            VisionMeterClient visionMeterClient) {
        this(assetService, meterService, readingService, tariffService, amortizationService,
                appSettingService, visionMeterClient, null, null, null, null);
    }

    public EnergyView(
            EnergyAssetService assetService,
            MeterService meterService,
            MeterReadingService readingService,
            EnergyTariffService tariffService,
            EnergyAmortizationService amortizationService,
            AppSettingService appSettingService,
            VisionMeterClient visionMeterClient,
            EnergyHouseService houseService) {
        this(assetService, meterService, readingService, tariffService, amortizationService,
                appSettingService, visionMeterClient, houseService, null, null, null);
    }

    public EnergyView(
            EnergyAssetService assetService,
            MeterService meterService,
            MeterReadingService readingService,
            EnergyTariffService tariffService,
            EnergyAmortizationService amortizationService,
            AppSettingService appSettingService,
            VisionMeterClient visionMeterClient,
            EnergyHouseService houseService,
            UtilityBillVerificationService billVerificationService) {
        this(assetService, meterService, readingService, tariffService, amortizationService,
                appSettingService, visionMeterClient, houseService, billVerificationService, null, null);
    }

    public EnergyView(
            EnergyAssetService assetService,
            MeterService meterService,
            MeterReadingService readingService,
            EnergyTariffService tariffService,
            EnergyAmortizationService amortizationService,
            AppSettingService appSettingService,
            VisionMeterClient visionMeterClient,
            EnergyHouseService houseService,
            UtilityBillVerificationService billVerificationService,
            MeterReadingPhotoService photoService) {
        this(assetService, meterService, readingService, tariffService, amortizationService,
                appSettingService, visionMeterClient, houseService, billVerificationService, photoService, null);
    }

    @Autowired
    public EnergyView(
            EnergyAssetService assetService,
            MeterService meterService,
            MeterReadingService readingService,
            EnergyTariffService tariffService,
            EnergyAmortizationService amortizationService,
            AppSettingService appSettingService,
            VisionMeterClient visionMeterClient,
            @Autowired(required = false) EnergyHouseService houseService,
            @Autowired(required = false) UtilityBillVerificationService billVerificationService,
            @Autowired(required = false) MeterReadingPhotoService photoService,
            @Autowired(required = false) EnergySyncService energySyncService) {
        this.assetService = assetService;
        this.meterService = meterService;
        this.readingService = readingService;
        this.tariffService = tariffService;
        this.amortizationService = amortizationService;
        this.appSettingService = appSettingService;
        this.photoService = photoService;
        this.houseService = houseService;
        this.energySyncService = energySyncService;
        this.houseDialog = houseService != null ? new EnergyHouseDialog(houseService) : null;
        this.dataSourceDialog = energySyncService != null ? new EnergyDataSourceDialog(energySyncService) : null;

        this.batchReadingDialog = new BatchMeterReadingDialog(meterService, readingService);
        this.photoImportDialog = (appSettingService != null && visionMeterClient != null)
                ? new PhotoReadingImportDialog(
                        meterService, readingService, appSettingService, visionMeterClient, photoService)
                : null;
        this.assetEditorDialog = new EnergyAssetEditorDialog(assetService);
        this.meterEditorDialog = new MeterEditorDialog(meterService, assetService, energySyncService, readingService);
        this.tariffEditorDialog = new EnergyTariffEditorDialog(tariffService);
        this.billCheckDialog = billVerificationService != null
                ? new UtilityBillCheckDialog(billVerificationService, meterService, photoService)
                : null;

        this.readingsTab = new Tab(getTranslation("energy.tab.readings"));
        this.amortizationTab = new Tab(getTranslation("energy.tab.amortization"));
        this.masterDataTab = new Tab(getTranslation("energy.tab.masterdata"));
        this.actionMenu = new ActionMenu(getTranslation("ui.action-menu.tooltip"));
        this.headerLayout = actionMenu.createTitleHeader(getTranslation("energy.view.title"));
        configureHouseSelector();
        this.kpiRow = createKpiRow();
        this.kpiRow.addClassNames(LumoUtility.Margin.Bottom.XSMALL, ResponsiveStyles.HIDE_ON_SHORT_SCREEN);
        this.kpiRow.setVisible(kpisVisible);

        setSizeFull();
        setPadding(false);
        addClassNames(LumoUtility.Padding.Horizontal.MEDIUM, LumoUtility.Padding.Vertical.XSMALL);
        setSpacing(false);
        getStyle().set("overflow-y", "auto").set("overflow-x", "hidden").set("min-width", "0");

        configureAmortizationGrid();
        configureMetersGrid();
        configureTariffsGrid();
        configureDataSourcesGrid();

        tabBar.add(readingsTab, amortizationTab, masterDataTab);
        tabBar.setWidthFull();
        tabBar.setVisible(false);
        tabBar.addSelectedChangeListener(event -> renderSelectedTab());

        tabContent.setSizeFull();
        tabContent.setPadding(false);
        tabContent.getStyle().set("min-height", "400px").set("min-width", "0");

        add(headerLayout, kpiRow, tabBar, tabContent);
        expand(tabContent);
        reloadAccessibleHouses();
        refreshAll();
        renderSelectedTab();
    }

    @Override
    public String getPageTitle() {
        return getTranslation("energy.view.page-title");
    }

    @Override
    public void beforeEnter(BeforeEnterEvent event) {
        Map<String, List<String>> params = event.getLocation().getQueryParameters().getParameters();
        List<String> houseParam = params.get("house");
        if (houseParam != null && !houseParam.isEmpty() && houseService != null) {
            try {
                UUID requestedId = UUID.fromString(houseParam.get(0));
                if (accessibleHouses.stream().anyMatch(h -> Objects.equals(h.getId(), requestedId))
                        && !Objects.equals(selectedHouseId, requestedId)) {
                    selectedHouseId = requestedId;
                    accessibleHouses.stream()
                            .filter(h -> Objects.equals(h.getId(), selectedHouseId))
                            .findFirst()
                            .ifPresent(houseSelector::setValue);
                    refreshAll();
                }
            } catch (IllegalArgumentException ignored) {
                // Ignore malformed query parameter.
            }
        }

        List<String> tabParam = params.get("tab");
        if (tabParam != null && !tabParam.isEmpty()) {
            switch (tabParam.get(0)) {
                case "readings" -> tabBar.setSelectedTab(readingsTab);
                case "amortization" -> tabBar.setSelectedTab(amortizationTab);
                case "masterdata" -> tabBar.setSelectedTab(masterDataTab);
                default -> { }
            }
            renderSelectedTab();
        }
    }

    private void rebuildActionMenu() {
        actionMenu.clear();
        Tab selected = tabBar.getSelectedTab();

        if (canEditCurrentHouse()) {
            actionMenu.addAction(
                    getTranslation("energy.button.batch-entry"),
                    VaadinIcon.PLUS,
                    () -> batchReadingDialog.openForCreate(this::refreshAll, selectedHouseId));

            if (photoImportDialog != null && appSettingService.getVisionConfig().isConfigured()) {
                actionMenu.addAction(
                        getTranslation("energy.button.photo-import"),
                        VaadinIcon.CAMERA,
                        () -> photoImportDialog.openForImport(this::refreshAll, selectedHouseId));
            }

            if (billCheckDialog != null) {
                actionMenu.addAction(
                        getTranslation("energy.button.bill-check"),
                        VaadinIcon.FILE_TEXT_O,
                        () -> billCheckDialog.openForCheck(selectedHouseId, this::refreshAll));
            }
            if (energySyncService != null) {
                actionMenu.addAction(
                        getTranslation("energy.button.sync-devices"),
                        VaadinIcon.REFRESH,
                        this::syncCurrentHouseDevices);
            }

            if (selected == amortizationTab) {
                actionMenu.addSeparator();
                actionMenu.addAction(
                        getTranslation("energy.button.new-asset"),
                        VaadinIcon.PLUS_CIRCLE_O,
                        () -> assetEditorDialog.openForCreate(this::refreshAll, selectedHouseId));
            } else if (selected == masterDataTab) {
                actionMenu.addSeparator();
                actionMenu.addAction(
                        getTranslation("energy.button.new-meter"),
                        VaadinIcon.PLUS_CIRCLE_O,
                        () -> meterEditorDialog.openForCreate(this::refreshAll, selectedHouseId));
                actionMenu.addAction(
                        getTranslation("energy.button.new-tariff"),
                        VaadinIcon.PLUS_CIRCLE_O,
                        () -> tariffEditorDialog.openForCreate(this::refreshAll, selectedHouseId));
                if (dataSourceDialog != null) {
                    actionMenu.addAction(
                            getTranslation("energy.button.new-data-source"),
                            VaadinIcon.PLUG,
                            () -> dataSourceDialog.openForCreate(selectedHouseId, this::refreshAll));
                }
            }
            actionMenu.addSeparator();
        }

        if (houseDialog != null && isCurrentUserAdmin()) {
            actionMenu.addAction(
                    getTranslation("energy.house.manage"),
                    VaadinIcon.HOME,
                    () -> houseDialog.openDialog(this::onHousesChanged));
            actionMenu.addSeparator();
        }

        if (selected == readingsTab) {
            actionMenu.addToggle(
                    getTranslation("energy.readings.month-end-only"),
                    monthEndOnly,
                    this::setMonthEndOnly);
        }
        actionMenu.addToggle(
                getTranslation("ui.action-menu.show-kpis"),
                kpisVisible,
                this::setKpisVisible);
    }

    private void setMonthEndOnly(boolean monthEndOnly) {
        this.monthEndOnly = monthEndOnly;
        refreshAll();
    }

    private void configureHouseSelector() {
        houseSelector.setPlaceholder(getTranslation("energy.house.selector.label"));
        houseSelector.setItemLabelGenerator(EnergyHouse::getName);
        houseSelector.setClearButtonVisible(false);
        houseSelector.addValueChangeListener(event -> {
            if (event.isFromClient()) {
                selectedHouseId = event.getValue() != null ? event.getValue().getId() : null;
                refreshAll();
                renderSelectedTab();
            }
        });
    }

    private void reloadAccessibleHouses() {
        if (houseService == null) {
            accessibleHouses = List.of();
            selectedHouseId = null;
            return;
        }
        accessibleHouses = houseService.findAccessibleHousesForCurrentUser();
        if (accessibleHouses.isEmpty()) {
            selectedHouseId = null;
        } else if (selectedHouseId == null
                || accessibleHouses.stream().noneMatch(h -> Objects.equals(h.getId(), selectedHouseId))) {
            selectedHouseId = accessibleHouses.get(0).getId();
        }

        houseSelector.setVisible(false);
        if (houseSelector.getParent().isPresent()) {
            headerLayout.remove(houseSelector);
        }
        houseSelector.setItems(accessibleHouses);
        accessibleHouses.stream()
                .filter(h -> Objects.equals(h.getId(), selectedHouseId))
                .findFirst()
                .ifPresent(houseSelector::setValue);
    }

    private void onHousesChanged() {
        reloadAccessibleHouses();
        refreshAll();
        renderSelectedTab();
        if (UI.getCurrent() != null) {
            UI.getCurrent().getPage().reload();
        }
    }

    private boolean hasHouseAccess() {
        return houseService == null || selectedHouseId != null;
    }

    private boolean canEditCurrentHouse() {
        return houseService == null
                || (selectedHouseId != null && houseService.canEditHouseForCurrentUser(selectedHouseId));
    }

    private static boolean isCurrentUserAdmin() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null
                && authentication.isAuthenticated()
                && authentication.getAuthorities().stream()
                        .anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
    }

    private void setKpisVisible(boolean visible) {
        this.kpisVisible = visible;
        kpiRow.setVisible(visible);
    }

    private HorizontalLayout createKpiRow() {
        VerticalLayout investmentCard = createKpiCard(
                getTranslation("energy.kpi.total-investment"), totalInvestmentValue);
        VerticalLayout amortizedCard = createKpiCard(
                getTranslation("energy.kpi.total-amortized"), totalAmortizedValue);
        VerticalLayout remainingCard = createKpiCard(
                getTranslation("energy.kpi.remaining-cost"), remainingCostValue);
        VerticalLayout metersCard = createKpiCard(
                getTranslation("energy.kpi.active-meters"), activeMetersValue);

        HorizontalLayout row = new HorizontalLayout(investmentCard, amortizedCard, remainingCard, metersCard);
        row.setWidthFull();
        row.setSpacing(true);
        row.getStyle().set("flex-wrap", "wrap");
        return row;
    }

    private VerticalLayout createKpiCard(String label, Span value) {
        value.addClassNames(LumoUtility.FontSize.LARGE, LumoUtility.FontWeight.BOLD);

        Span labelSpan = new Span(label);
        labelSpan.addClassNames(LumoUtility.TextColor.SECONDARY, LumoUtility.FontSize.XSMALL);

        VerticalLayout card = new VerticalLayout(labelSpan, value);
        card.setPadding(false);
        card.setSpacing(false);
        card.getStyle().set("flex", "1 1 150px");
        card.setMinWidth("150px");
        card.addClassNames(
                LumoUtility.Padding.Vertical.XSMALL,
                LumoUtility.Padding.Horizontal.MEDIUM,
                LumoUtility.Background.CONTRAST_5,
                LumoUtility.BorderRadius.MEDIUM,
                LumoUtility.BoxShadow.SMALL);
        return card;
    }

    private void renderSelectedTab() {
        tabContent.removeAll();
        if (!hasHouseAccess()) {
            tabBar.setVisible(false);
            kpiRow.setVisible(false);
            Paragraph emptyMessage = new Paragraph(getTranslation("energy.house.empty"));
            emptyMessage.addClassName(LumoUtility.TextColor.SECONDARY);
            tabContent.add(emptyMessage);
            rebuildActionMenu();
            return;
        }
        tabBar.setVisible(false);
        kpiRow.setVisible(kpisVisible);
        Tab selected = tabBar.getSelectedTab();
        if (selected == readingsTab) {
            readingsGrid.setSizeFull();
            readingsGrid.getStyle().set("min-height", "380px");
            tabContent.add(readingsGrid);
            tabContent.expand(readingsGrid);
        } else if (selected == amortizationTab) {
            amortizationGrid.setSizeFull();
            amortizationGrid.getStyle().set("min-height", "380px");
            tabContent.add(amortizationGrid);
            tabContent.expand(amortizationGrid);
        } else {
            Component masterDataLayout = createMasterDataLayout();
            tabContent.add(masterDataLayout);
            tabContent.expand(masterDataLayout);
        }
        rebuildActionMenu();
    }

    private Component createMasterDataLayout() {
        H3 metersTitle = new H3(getTranslation("energy.meter.column.name"));
        metersTitle.addClassName(LumoUtility.Margin.NONE);

        H3 tariffsTitle = new H3(getTranslation("energy.tariff.column.name"));
        tariffsTitle.addClassName(LumoUtility.Margin.NONE);

        Checkbox showExpiredCheckbox = new Checkbox(getTranslation("energy.tariff.show-expired"));
        showExpiredCheckbox.setValue(showExpiredTariffs);
        showExpiredCheckbox.addValueChangeListener(event -> {
            showExpiredTariffs = Boolean.TRUE.equals(event.getValue());
            refreshAll();
        });

        HorizontalLayout tariffsHeader = new HorizontalLayout(tariffsTitle, showExpiredCheckbox);
        tariffsHeader.setAlignItems(Alignment.CENTER);
        tariffsHeader.addClassNames(LumoUtility.Gap.MEDIUM);

        metersGrid.setWidthFull();
        metersGrid.setHeight("300px");
        metersGrid.getStyle().set("min-width", "0");
        tariffsGrid.setWidthFull();
        tariffsGrid.setHeight("260px");
        tariffsGrid.getStyle().set("min-width", "0");

        VerticalLayout layout = new VerticalLayout(metersTitle, metersGrid, tariffsHeader, tariffsGrid);
        if (energySyncService != null) {
            H3 sourcesTitle = new H3(getTranslation("energy.source.title"));
            sourcesTitle.addClassName(LumoUtility.Margin.NONE);
            HorizontalLayout sourcesHeader = new HorizontalLayout(sourcesTitle);
            sourcesHeader.setAlignItems(Alignment.CENTER);
            if (canEditCurrentHouse() && dataSourceDialog != null) {
                Button addSourceBtn = new Button(
                        getTranslation("energy.button.new-data-source"),
                        VaadinIcon.PLUS.create(),
                        e -> dataSourceDialog.openForCreate(selectedHouseId, this::refreshAll));
                addSourceBtn.addThemeVariants(ButtonVariant.LUMO_SMALL);
                sourcesHeader.add(addSourceBtn);
            }
            dataSourcesGrid.setWidthFull();
            dataSourcesGrid.setHeight("220px");
            dataSourcesGrid.getStyle().set("min-width", "0");
            layout.add(sourcesHeader, dataSourcesGrid);
        }
        layout.setSizeFull();
        layout.setPadding(false);
        layout.getStyle().set("min-width", "0");
        return layout;
    }

    Grid<EnergyTariff> getTariffsGridForTest() {
        return tariffsGrid;
    }

    void setShowExpiredTariffsForTest(boolean showExpiredTariffs) {
        this.showExpiredTariffs = showExpiredTariffs;
        refreshAll();
    }

    ActionMenu getActionMenuForTest() {
        return actionMenu;
    }

    HorizontalLayout getKpiRowForTest() {
        return kpiRow;
    }

    Grid<EnergyDateRow> getReadingsGridForTest() {
        return readingsGrid;
    }

    void refreshForTest() {
        refreshAll();
    }

    private void rebuildReadingsGridColumns(List<Meter> activeMeters) {
        if (groupHeaderRow != null) {
            readingsGrid.removeHeaderRow(groupHeaderRow);
            groupHeaderRow = null;
        }
        readingsGrid.removeAllColumns();

        List<Meter> orderedMeters = new ArrayList<>(activeMeters);
        orderedMeters.sort(EnergyView::compareMetersForDisplay);

        Grid.Column<EnergyDateRow> dateColumn = readingsGrid
                .addColumn(row -> DATE_FORMAT.format(row.readingDate()))
                .setHeader(getTranslation("energy.readings.column.date"))
                .setComparator(Comparator.comparing(EnergyDateRow::readingDate))
                .setSortable(true)
                .setFrozen(true)
                .setAutoWidth(true);

        List<MeterColumnEntry> meterColumns = new ArrayList<>();
        for (Meter meter : orderedMeters) {
            UUID meterId = meter.getId();
            Grid.Column<EnergyDateRow> col = readingsGrid
                    .addColumn(row -> formatMeterCell(row.readingFor(meterId)))
                    .setHeader(shortColumnHeader(meter))
                    .setTooltipGenerator(row -> buildMeterTooltip(meter, row.readingFor(meterId)))
                    .setTextAlign(ColumnTextAlign.END)
                    .setAutoWidth(true);
            meterColumns.add(new MeterColumnEntry(meter, groupRank(meter.getType()), col));
        }

        Grid.Column<EnergyDateRow> selfConsumptionCol = readingsGrid
                .addColumn(row -> formatQuantity(row.pvSelfConsumptionKwh()))
                .setHeader(getTranslation("energy.readings.column.self-consumption"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        Grid.Column<EnergyDateRow> feedInCol = readingsGrid
                .addColumn(row -> formatCurrency(row.feedInRevenueEur()))
                .setHeader(getTranslation("energy.readings.column.feed-in-revenue"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        Grid.Column<EnergyDateRow> savingsCol = readingsGrid
                .addColumn(row -> formatCurrency(row.selfConsumptionSavingsEur()))
                .setHeader(getTranslation("energy.readings.column.self-consumption-savings"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        Grid.Column<EnergyDateRow> wallboxCol = readingsGrid
                .addColumn(row -> formatCurrency(row.wallboxAdvantageEur()))
                .setHeader(getTranslation("energy.readings.column.wallbox-advantage"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        Grid.Column<EnergyDateRow> benefitCol = readingsGrid
                .addColumn(row -> formatCurrency(row.totalPeriodBenefitEur()))
                .setHeader(getTranslation("energy.readings.column.total-benefit"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        readingsGrid.addColumn(new ComponentRenderer<>(this::renderReadingRowActions))
                .setHeader(getTranslation("energy.readings.column.actions"))
                .setFrozenToEnd(true)
                .setFlexGrow(0)
                .setAutoWidth(true);

        groupHeaderRow = readingsGrid.prependHeaderRow();
        applyGroupedHeaders(groupHeaderRow, meterColumns,
                List.of(selfConsumptionCol, feedInCol, savingsCol, wallboxCol, benefitCol));

        readingsGrid.addThemeVariants(
                GridVariant.LUMO_ROW_STRIPES,
                GridVariant.LUMO_COLUMN_BORDERS,
                GridVariant.LUMO_COMPACT);
        readingsGrid.sort(List.of(new GridSortOrder<>(dateColumn, SortDirection.DESCENDING)));
    }

    private void applyGroupedHeaders(
            HeaderRow topRow,
            List<MeterColumnEntry> meterColumns,
            List<Grid.Column<EnergyDateRow>> evalColumns) {
        int i = 0;
        while (i < meterColumns.size()) {
            int currentGroup = meterColumns.get(i).groupRank();
            String unit = meterColumns.get(i).meter().getUnit();
            List<Grid.Column<EnergyDateRow>> run = new ArrayList<>();
            while (i < meterColumns.size() && meterColumns.get(i).groupRank() == currentGroup) {
                run.add(meterColumns.get(i).column());
                i++;
            }
            String groupTitle = groupHeaderLabel(currentGroup, unit);
            if (run.size() == 1) {
                topRow.getCell(run.get(0)).setText(groupTitle);
            } else {
                topRow.join(run.toArray(new Grid.Column[0])).setText(groupTitle);
            }
        }

        if (evalColumns.size() > 1) {
            topRow.join(evalColumns.toArray(new Grid.Column[0]))
                    .setText(getTranslation("energy.readings.group.evaluation"));
        }
    }

    private String groupHeaderLabel(int groupRank, String unit) {
        return switch (groupRank) {
            case 1 -> getTranslation("energy.readings.group.water", unit);
            case 2 -> getTranslation("energy.readings.group.gas", unit);
            case 3 -> getTranslation("energy.readings.group.electricity", unit);
            case 4 -> getTranslation("energy.readings.group.pv", unit);
            case 5 -> getTranslation("energy.readings.group.wallbox", unit);
            default -> unit;
        };
    }

    static int groupRank(MeterType type) {
        if (type == null) {
            return 99;
        }
        return switch (type) {
            case WATER -> 1;
            case GAS -> 2;
            case GRID_IMPORT, GRID_EXPORT -> 3;
            case PV_GENERATION -> 4;
            case WALLBOX_COMPANY, WALLBOX_PRIVATE -> 5;
        };
    }

    static String shortColumnHeader(Meter meter) {
        if (meter == null || meter.getName() == null) {
            return "";
        }
        String name = meter.getName().trim();
        for (String prefix : List.of("Wasser ", "Strom ", "PV ", "Wallbox ")) {
            if (name.regionMatches(true, 0, prefix, 0, prefix.length())
                    && name.length() > prefix.length()) {
                return name.substring(prefix.length()).trim();
            }
        }
        return name;
    }

    private String formatMeterCell(MeterReading reading) {
        Locale locale = UI.getCurrent() != null ? UI.getCurrent().getLocale() : Locale.GERMAN;
        return formatMeterValueOnly(reading, locale);
    }

    static String formatMeterValueOnly(MeterReading reading, Locale locale) {
        if (reading == null || reading.getReadingValue() == null) {
            return "—";
        }
        return formatQuantityWithLocale(reading.getReadingValue(), locale);
    }

    private String buildMeterTooltip(Meter meter, MeterReading reading) {
        if (reading == null || reading.getReadingValue() == null) {
            return "";
        }
        BigDecimal delta = reading.getConsumptionDelta();
        if (delta == null) {
            return getTranslation("energy.readings.tooltip.initial");
        }
        Locale locale = UI.getCurrent() != null ? UI.getCurrent().getLocale() : Locale.GERMAN;
        BigDecimal avg = averageDeltasByMeter.get(meter.getId());
        String deltaStr = formatQuantityWithLocale(delta, locale);
        String avgStr = avg != null ? formatQuantityWithLocale(avg, locale) : deltaStr;
        String comparison = formatAverageComparison(delta, avg, locale);
        return getTranslation("energy.readings.tooltip.delta",
                deltaStr, meter.getUnit(), avgStr, comparison);
    }

    static String formatAverageComparison(BigDecimal delta, BigDecimal average, Locale locale) {
        if (delta == null || average == null || average.signum() <= 0) {
            return "±0% vs. Ø";
        }
        BigDecimal diffPercent = delta.subtract(average)
                .multiply(new BigDecimal("100"))
                .divide(average, 0, RoundingMode.HALF_UP);
        String sign = diffPercent.signum() > 0 ? "+" : "";
        return sign + diffPercent.toPlainString() + "% vs. Ø";
    }

    private record MeterColumnEntry(
            Meter meter,
            int groupRank,
            Grid.Column<EnergyDateRow> column) {
    }

    private HorizontalLayout renderReadingRowActions(EnergyDateRow row) {
        HorizontalLayout actions = new HorizontalLayout();
        boolean hasPhotos = photoService != null && row.readingsByMeter().values().stream()
                .map(MeterReading::getId)
                .filter(Objects::nonNull)
                .anyMatch(archivedPhotoReadingIds::contains);
        if (hasPhotos) {
            actions.add(GridActionButton.create(
                    VaadinIcon.CAMERA,
                    getTranslation("energy.photo.archive.view"),
                    e -> openReadingPhotosDialog(row)));
        }
        if (canEditCurrentHouse()) {
            actions.add(GridActionButton.create(
                    VaadinIcon.EDIT,
                    getTranslation("energy.readings.action.edit-row"),
                    e -> batchReadingDialog.openForEdit(row, this::refreshAll, selectedHouseId)));

            actions.add(GridActionButton.createDanger(
                    VaadinIcon.TRASH,
                    getTranslation("energy.readings.action.delete-row"),
                    e -> {
                        readingService.deleteReadingsForDate(selectedHouseId, row.readingDate());
                        Notification.show(getTranslation("energy.notification.deleted"),
                                3000, Notification.Position.BOTTOM_START);
                        refreshAll();
                    }));
        }
        return actions;
    }

    private void openReadingPhotosDialog(EnergyDateRow row) {
        if (photoService == null) {
            return;
        }
        Dialog dialog = new Dialog();
        dialog.setHeaderTitle(getTranslation(
                "energy.photo.archive.dialog.title", DATE_FORMAT.format(row.readingDate())));
        dialog.setWidth("760px");
        dialog.setMaxWidth("94vw");

        VerticalLayout list = new VerticalLayout();
        list.setPadding(false);
        list.setSpacing(true);

        boolean editable = canEditCurrentHouse();
        row.readingsByMeter().forEach((meterId, reading) -> {
            if (reading == null || reading.getId() == null || !archivedPhotoReadingIds.contains(reading.getId())) {
                return;
            }
            Optional<MeterReadingPhoto> maybePhoto = photoService.findByReadingId(reading.getId());
            if (maybePhoto.isEmpty()) {
                return;
            }
            MeterReadingPhoto photo = maybePhoto.get();
            Meter meter = metersById.get(meterId);
            String meterName = meter != null ? meter.getName() : "-";
            String title = meterName + " · " + formatQuantity(reading.getReadingValue())
                    + (meter != null && meter.getUnit() != null ? " " + meter.getUnit() : "");

            Span heading = new Span(title);
            heading.addClassNames(LumoUtility.FontWeight.SEMIBOLD);

            Image preview = new Image(MeterPhotoUiHelper.toDataUri(photo), title);
            preview.setWidthFull();
            preview.getStyle().set("max-height", "360px").set("object-fit", "contain")
                    .set("border-radius", "var(--lumo-border-radius-m)");

            String downloadName = new de.in.mp.energy.ArchivedMeterPhoto(
                    photo, row.readingDate(), reading.getReadingValue()).downloadFileName(meterName);
            Button downloadBtn = new Button(
                    getTranslation("energy.photo.archive.download"), VaadinIcon.DOWNLOAD_ALT.create());
            downloadBtn.addThemeVariants(ButtonVariant.LUMO_SMALL, ButtonVariant.LUMO_PRIMARY);
            HorizontalLayout photoActions = new HorizontalLayout(
                    MeterPhotoUiHelper.createDownloadAnchor(downloadBtn, photo, downloadName));

            if (editable) {
                Button deletePhotoBtn = GridActionButton.createDanger(
                        VaadinIcon.TRASH,
                        getTranslation("energy.photo.archive.delete"),
                        ev -> {
                            photoService.deleteByReadingId(reading.getId());
                            Notification.show(getTranslation("energy.photo.archive.deleted"),
                                    3000, Notification.Position.BOTTOM_START);
                            dialog.close();
                            refreshAll();
                        });
                photoActions.add(deletePhotoBtn);
            }

            VerticalLayout card = new VerticalLayout(heading, preview, photoActions);
            card.setPadding(true);
            card.setSpacing(true);
            card.addClassNames(LumoUtility.Background.CONTRAST_5, LumoUtility.BorderRadius.MEDIUM);
            list.add(card);
        });

        Button closeBtn = new Button(getTranslation("energy.bill.button.close"), ev -> dialog.close());
        HorizontalLayout footer = new HorizontalLayout(closeBtn);
        footer.setWidthFull();
        footer.setJustifyContentMode(com.vaadin.flow.component.orderedlayout.FlexComponent.JustifyContentMode.END);
        dialog.add(list, footer);
        dialog.open();
    }

    private void configureAmortizationGrid() {
        amortizationGrid.addColumn(s -> s.asset().getName())
                .setHeader(getTranslation("energy.amortization.column.asset"))
                .setAutoWidth(true);

        amortizationGrid.addColumn(s -> DATE_FORMAT.format(s.asset().getInstallationDate()))
                .setHeader(getTranslation("energy.amortization.column.installation-date"))
                .setAutoWidth(true);

        amortizationGrid.addColumn(s -> formatCurrency(s.asset().getInvestmentCost()))
                .setHeader(getTranslation("energy.amortization.column.investment"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        amortizationGrid.addColumn(s -> formatCurrency(s.asset().getInitialAmortized()))
                .setHeader(getTranslation("energy.amortization.column.initial-amortized"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        amortizationGrid.addColumn(s -> formatCurrency(s.feedInRevenueEur()))
                .setHeader(getTranslation("energy.amortization.column.feed-in"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        amortizationGrid.addColumn(s -> formatCurrency(s.selfConsumptionSavingsEur()))
                .setHeader(getTranslation("energy.amortization.column.savings"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        amortizationGrid.addColumn(s -> formatCurrency(s.wallboxAdvantageEur()))
                .setHeader(getTranslation("energy.amortization.column.wallbox"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        amortizationGrid.addColumn(new ComponentRenderer<>(this::renderAmortizationProgress))
                .setHeader(getTranslation("energy.amortization.column.progress"))
                .setAutoWidth(true);

        amortizationGrid.addColumn(s -> formatCurrency(s.remainingCostEur()))
                .setHeader(getTranslation("energy.amortization.column.remaining"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        amortizationGrid.addColumn(new ComponentRenderer<>(this::renderAmortizationStatus))
                .setHeader(getTranslation("energy.amortization.column.status"))
                .setAutoWidth(true);

        amortizationGrid.addColumn(new ComponentRenderer<>(this::renderAssetActions))
                .setHeader(getTranslation("energy.amortization.column.actions"))
                .setAutoWidth(true);

        amortizationGrid.addThemeVariants(GridVariant.LUMO_ROW_STRIPES, GridVariant.LUMO_COLUMN_BORDERS);
    }

    private Component renderAmortizationProgress(AssetAmortizationSummary summary) {
        BigDecimal cost = summary.asset().getInvestmentCost();
        double progress = 0;
        if (cost != null && cost.signum() > 0) {
            progress = summary.totalAmortizedEur().divide(cost, 4, RoundingMode.HALF_UP).doubleValue();
        }
        ProgressBar bar = new ProgressBar(0, 1, Math.max(0, Math.min(1, progress)));
        Span label = new Span(formatCurrency(summary.totalAmortizedEur())
                + " (" + summary.amortizedPercent() + "%)");

        VerticalLayout layout = new VerticalLayout(label, bar);
        layout.setPadding(false);
        layout.setSpacing(false);
        return layout;
    }

    private Span renderAmortizationStatus(AssetAmortizationSummary summary) {
        String key = summary.amortized()
                ? "energy.amortization.status.amortized"
                : "energy.amortization.status.running";
        Span badge = new Span(getTranslation(key));
        badge.getElement().getThemeList().add("badge");
        badge.getElement().getThemeList().add("pill");
        badge.getElement().getThemeList().add(summary.amortized() ? "success" : "primary");
        return badge;
    }

    private HorizontalLayout renderAssetActions(AssetAmortizationSummary summary) {
        if (!canEditCurrentHouse()) {
            return new HorizontalLayout();
        }
        Button editButton = GridActionButton.create(
                VaadinIcon.EDIT,
                getTranslation("energy.action.edit"),
                e -> assetEditorDialog.openForEdit(summary.asset(), this::refreshAll));
        return new HorizontalLayout(editButton);
    }

    private void configureMetersGrid() {
        metersGrid.addColumn(Meter::getName)
                .setHeader(getTranslation("energy.meter.column.name"))
                .setAutoWidth(true);

        metersGrid.addColumn(Meter::getSerialNumber)
                .setHeader(getTranslation("energy.meter.column.serial"))
                .setAutoWidth(true);

        metersGrid.addColumn(m -> getTranslation("energy.meter.type." + m.getType().name()))
                .setHeader(getTranslation("energy.meter.column.type"))
                .setAutoWidth(true);

        metersGrid.addColumn(Meter::getUnit)
                .setHeader(getTranslation("energy.meter.column.unit"))
                .setAutoWidth(true);

        metersGrid.addColumn(m -> formatQuantity(m.getConversionFactor()))
                .setHeader(getTranslation("energy.meter.column.conversion"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        metersGrid.addColumn(m -> m.getOverflowThreshold() != null ? formatQuantity(m.getOverflowThreshold()) : "—")
                .setHeader(getTranslation("energy.meter.column.overflow"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        metersGrid.addColumn(m -> m.getAssetId() != null ? assetNamesById.getOrDefault(m.getAssetId(), "—") : "—")
                .setHeader(getTranslation("energy.meter.column.asset"))
                .setAutoWidth(true);

        metersGrid.addColumn(Meter::getDisplayOrder)
                .setHeader(getTranslation("energy.meter.column.order"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        metersGrid.addColumn(m -> getTranslation(m.isActive()
                        ? "energy.meter.status.active"
                        : "energy.meter.status.inactive"))
                .setHeader(getTranslation("energy.meter.column.status"))
                .setAutoWidth(true);

        metersGrid.addColumn(new ComponentRenderer<>(this::renderMeterActions))
                .setHeader(getTranslation("energy.readings.column.actions"))
                .setFrozenToEnd(true)
                .setFlexGrow(0)
                .setAutoWidth(true);

        metersGrid.addThemeVariants(GridVariant.LUMO_ROW_STRIPES, GridVariant.LUMO_COLUMN_BORDERS);
    }

    private HorizontalLayout renderMeterActions(Meter meter) {
        if (!canEditCurrentHouse()) {
            return new HorizontalLayout();
        }
        Button editButton = GridActionButton.create(
                VaadinIcon.EDIT,
                getTranslation("energy.action.edit"),
                e -> meterEditorDialog.openForEdit(meter, this::refreshAll));
        return new HorizontalLayout(editButton);
    }

    private void configureTariffsGrid() {
        tariffsGrid.addColumn(EnergyTariff::getName)
                .setHeader(getTranslation("energy.tariff.column.name"))
                .setAutoWidth(true);

        tariffsGrid.addColumn(t -> getTranslation("energy.meter.type." + t.getForMeterType().name()))
                .setHeader(getTranslation("energy.tariff.column.type"))
                .setAutoWidth(true);

        tariffsGrid.addColumn(t -> DATE_FORMAT.format(t.getValidFrom()))
                .setHeader(getTranslation("energy.tariff.column.valid-from"))
                .setAutoWidth(true);

        tariffsGrid.addColumn(t -> t.getValidTo() != null
                        ? DATE_FORMAT.format(t.getValidTo())
                        : getTranslation("energy.tariff.valid-open"))
                .setHeader(getTranslation("energy.tariff.column.valid-to"))
                .setAutoWidth(true);

        tariffsGrid.addColumn(t -> t.getUnitPriceEur().stripTrailingZeros().toPlainString() + " €")
                .setHeader(getTranslation("energy.tariff.column.unit-price"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        tariffsGrid.addColumn(t -> formatCurrency(t.getMonthlyBaseFeeEur()))
                .setHeader(getTranslation("energy.tariff.column.base-fee"))
                .setTextAlign(ColumnTextAlign.END)
                .setAutoWidth(true);

        tariffsGrid.addColumn(new ComponentRenderer<>(this::renderTariffActions))
                .setHeader(getTranslation("energy.readings.column.actions"))
                .setFrozenToEnd(true)
                .setFlexGrow(0)
                .setAutoWidth(true);

        tariffsGrid.addThemeVariants(GridVariant.LUMO_ROW_STRIPES, GridVariant.LUMO_COLUMN_BORDERS);
    }

    private void configureDataSourcesGrid() {
        dataSourcesGrid.addColumn(EnergyDataSource::getName)
                .setHeader(getTranslation("energy.source.column.name"))
                .setAutoWidth(true);

        dataSourcesGrid.addColumn(s -> getTranslation("energy.source.provider." + s.getProvider().name()))
                .setHeader(getTranslation("energy.source.column.provider"))
                .setAutoWidth(true);

        dataSourcesGrid.addColumn(EnergyDataSource::getBaseUrl)
                .setHeader(getTranslation("energy.source.column.url"))
                .setAutoWidth(true);

        dataSourcesGrid.addColumn(s -> getTranslation(s.isAutoSyncEnabled()
                        ? "energy.meter.status.active"
                        : "energy.meter.status.inactive"))
                .setHeader(getTranslation("energy.source.column.auto-sync"))
                .setAutoWidth(true);

        dataSourcesGrid.addColumn(s -> s.getLastSyncStatus() != null ? s.getLastSyncStatus() : "—")
                .setHeader(getTranslation("energy.source.column.status"))
                .setFlexGrow(1);

        dataSourcesGrid.addColumn(new ComponentRenderer<>(this::renderDataSourceActions))
                .setHeader(getTranslation("energy.readings.column.actions"))
                .setFrozenToEnd(true)
                .setFlexGrow(0)
                .setAutoWidth(true);

        dataSourcesGrid.addThemeVariants(GridVariant.LUMO_ROW_STRIPES, GridVariant.LUMO_COLUMN_BORDERS);
    }

    private HorizontalLayout renderDataSourceActions(EnergyDataSource source) {
        if (!canEditCurrentHouse() || dataSourceDialog == null) {
            return new HorizontalLayout();
        }
        Button editBtn = GridActionButton.create(
                VaadinIcon.EDIT,
                getTranslation("energy.action.edit"),
                e -> dataSourceDialog.openForEdit(source, this::refreshAll));
        Button deleteBtn = GridActionButton.createDanger(
                VaadinIcon.TRASH,
                getTranslation("energy.action.delete"),
                e -> {
                    energySyncService.deleteDataSource(source.getId());
                    refreshAll();
                    Notification.show(getTranslation("energy.notification.deleted"),
                            3000, Notification.Position.BOTTOM_START);
                });
        return new HorizontalLayout(editBtn, deleteBtn);
    }

    private void syncCurrentHouseDevices() {
        if (energySyncService == null || selectedHouseId == null) {
            return;
        }
        EnergySyncSummary summary = energySyncService.syncHouse(selectedHouseId);
        refreshAll();
        if (!summary.errors().isEmpty()) {
            Notification.show(getTranslation(
                    "energy.sync.partial-errors",
                    summary.readingsUpdated(),
                    summary.errors().size(),
                    String.join("; ", summary.errors())),
                    6000, Notification.Position.MIDDLE);
        } else if (summary.readingsUpdated() > 0) {
            Notification.show(getTranslation(
                    "energy.sync.completed",
                    summary.readingsUpdated(),
                    summary.sourcesChecked()),
                    4000, Notification.Position.BOTTOM_START);
        } else if (!summary.diagnostics().isEmpty()) {
            Notification.show(getTranslation(
                    "energy.sync.no-updates-details",
                    String.join(" | ", summary.diagnostics())),
                    7000, Notification.Position.MIDDLE);
        } else {
            Notification.show(getTranslation(
                    "energy.sync.no-updates",
                    summary.sourcesChecked()),
                    3500, Notification.Position.BOTTOM_START);
        }
    }

    private HorizontalLayout renderTariffActions(EnergyTariff tariff) {
        if (!canEditCurrentHouse()) {
            return new HorizontalLayout();
        }
        Button editButton = GridActionButton.create(
                VaadinIcon.EDIT,
                getTranslation("energy.action.edit"),
                e -> tariffEditorDialog.openForEdit(tariff, this::refreshAll));

        Button deleteButton = GridActionButton.createDanger(
                VaadinIcon.TRASH,
                getTranslation("energy.action.delete"),
                e -> {
                    tariffService.delete(tariff.getId());
                    Notification.show(getTranslation("energy.notification.deleted"),
                            3000, Notification.Position.BOTTOM_START);
                    refreshAll();
                });

        return new HorizontalLayout(editButton, deleteButton);
    }

    private static int compareMetersForDisplay(Meter a, Meter b) {
        int gCmp = Integer.compare(groupRank(a.getType()), groupRank(b.getType()));
        if (gCmp != 0) {
            return gCmp;
        }
        int oCmp = Integer.compare(a.getDisplayOrder(), b.getDisplayOrder());
        return oCmp != 0 ? oCmp : a.getName().compareToIgnoreCase(b.getName());
    }

    private static List<String> meterColumnSignature(List<Meter> activeMeters) {
        return activeMeters.stream()
                .sorted(EnergyView::compareMetersForDisplay)
                .map(m -> m.getId() + "|" + m.getName() + "|" + m.getType() + "|" + m.getUnit() + "|"
                        + m.getDisplayOrder())
                .toList();
    }

    private void refreshAll() {
        if (!hasHouseAccess()) {
            readingsGrid.setItems(List.of());
            amortizationGrid.setItems(List.of());
            metersGrid.setItems(List.of());
            tariffsGrid.setItems(List.of());
            totalInvestmentValue.setText(formatCurrency(BigDecimal.ZERO));
            totalAmortizedValue.setText(formatCurrency(BigDecimal.ZERO));
            remainingCostValue.setText(formatCurrency(BigDecimal.ZERO));
            activeMetersValue.setText("0");
            return;
        }
        List<EnergyAsset> assets = assetService.findByHouse(selectedHouseId);
        assetNamesById = assets.stream()
                .filter(a -> a.getId() != null)
                .collect(Collectors.toMap(EnergyAsset::getId, EnergyAsset::getName));

        List<Meter> activeMeters = meterService.findActiveByHouse(selectedHouseId);
        List<Meter> allMeters = meterService.findByHouse(selectedHouseId);
        metersById = allMeters.stream()
                .filter(m -> m.getId() != null)
                .collect(Collectors.toMap(Meter::getId, m -> m, (a, b) -> a));
        List<EnergyTariff> tariffs = tariffService.findByHouse(selectedHouseId);
        List<EnergyDateRow> dateRows = amortizationService.buildDateRows(selectedHouseId, monthEndOnly);
        averageDeltasByMeter = amortizationService.calculateAverageDeltasByMeter(dateRows);
        List<UUID> readingIds = dateRows.stream()
                .flatMap(r -> r.readingsByMeter().values().stream())
                .map(MeterReading::getId)
                .filter(Objects::nonNull)
                .toList();
        archivedPhotoReadingIds = photoService != null
                ? photoService.findArchivedReadingIds(readingIds)
                : Set.of();

        List<String> signature = meterColumnSignature(activeMeters);
        if (!signature.equals(configuredMeterSignature)) {
            boolean wasConfigured = configuredMeterSignature != null;
            if (wasConfigured) {
                // Replace the attached Grid instance rather than calling removeAllColumns/prependHeaderRow
                // on a live Vaadin Grid, which corrupts column-group DOM ordering in the browser.
                readingsGrid = new Grid<>(EnergyDateRow.class, false);
                groupHeaderRow = null;
            }
            rebuildReadingsGridColumns(activeMeters);
            configuredMeterSignature = signature;
            if (wasConfigured && tabBar.getSelectedTab() == readingsTab) {
                renderSelectedTab();
            }
        }
        List<EnergyTariff> visibleTariffs = showExpiredTariffs
                ? tariffs
                : tariffs.stream().filter(t -> isTariffActiveOn(t, LocalDate.now())).toList();

        readingsGrid.setItems(dateRows);
        amortizationGrid.setItems(amortizationService.calculateAssetAmortizations(selectedHouseId));
        metersGrid.setItems(allMeters);
        tariffsGrid.setItems(visibleTariffs);
        if (energySyncService != null) {
            dataSourcesGrid.setItems(energySyncService.findByHouse(selectedHouseId));
        }

        totalInvestmentValue.setText(formatCurrency(amortizationService.calculateTotalInvestmentCost(selectedHouseId)));
        totalAmortizedValue.setText(formatCurrency(amortizationService.calculateTotalAmortized(selectedHouseId)));
        remainingCostValue.setText(formatCurrency(amortizationService.calculateTotalRemainingCost(selectedHouseId)));
        activeMetersValue.setText(String.valueOf(activeMeters.size()));
    }

    static boolean isTariffActiveOn(EnergyTariff tariff, LocalDate date) {
        return tariff != null && (tariff.getValidTo() == null || !tariff.getValidTo().isBefore(date));
    }

    private String formatCurrency(BigDecimal amount) {
        Locale locale = UI.getCurrent() != null ? UI.getCurrent().getLocale() : Locale.GERMAN;
        return MoneyFormatter.format(amount != null ? amount : BigDecimal.ZERO, locale);
    }

    private String formatQuantity(BigDecimal value) {
        Locale locale = UI.getCurrent() != null ? UI.getCurrent().getLocale() : Locale.GERMAN;
        return formatQuantityWithLocale(value, locale);
    }

    private static String formatQuantityWithLocale(BigDecimal value, Locale locale) {
        if (value == null) {
            return "0";
        }
        NumberFormat numberFormat = NumberFormat.getNumberInstance(locale != null ? locale : Locale.GERMAN);
        numberFormat.setRoundingMode(RoundingMode.HALF_UP);
        numberFormat.setMinimumFractionDigits(0);
        numberFormat.setMaximumFractionDigits(0);
        return numberFormat.format(value);
    }
}


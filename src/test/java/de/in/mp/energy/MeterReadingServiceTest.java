package de.in.mp.energy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MeterReadingServiceTest {

    private MeterReadingRepository readingRepository;
    private MeterRepository meterRepository;
    private MeterReadingService service;

    @BeforeEach
    void setUp() {
        readingRepository = mock(MeterReadingRepository.class);
        meterRepository = mock(MeterRepository.class);
        service = new MeterReadingService(readingRepository, meterRepository);
    }

    @Test
    void calculateDeltaReturnsNullForFirstReadingAndDifferenceForSubsequentReading() {
        UUID meterId = UUID.randomUUID();
        Meter meter = meter(meterId, "Strom Gesamt", MeterType.GRID_IMPORT, null);
        List<MeterReading> history = new ArrayList<>();

        when(meterRepository.findById(meterId)).thenReturn(Optional.of(meter));
        when(readingRepository.findByMeterIdOrderByReadingDateAsc(meterId)).thenReturn(history);
        when(readingRepository.save(any(MeterReading.class))).thenAnswer(inv -> {
            MeterReading saved = inv.getArgument(0);
            if (!history.contains(saved)) {
                history.add(saved);
            }
            return saved;
        });

        MeterReading first = service.recordReading(meterId, LocalDate.of(2024, 1, 4), new BigDecimal("15881"), null);
        MeterReading second = service.recordReading(meterId, LocalDate.of(2024, 4, 30), new BigDecimal("17370"), null);

        assertThat(first.getConsumptionDelta()).isNull();
        assertThat(second.getConsumptionDelta()).isEqualByComparingTo("1489.000");
    }

    @Test
    void calculateDeltaHandlesMechanicalFiveDigitOverflowAutomatically() {
        // Real scenario from TBS10.ods: Strom HH jumps from 99634 on 02.05.2026 to 58.5 on 31.05.2026
        // With 100000 overflow threshold: delta = (100000 - 99634) + 58.5 = 366 + 58.5 = 424.5
        UUID meterId = UUID.randomUUID();
        Meter meter = meter(meterId, "Strom HH", MeterType.GRID_IMPORT, new BigDecimal("100000"));
        List<MeterReading> history = new ArrayList<>();

        when(meterRepository.findById(meterId)).thenReturn(Optional.of(meter));
        when(readingRepository.findByMeterIdOrderByReadingDateAsc(meterId)).thenReturn(history);
        when(readingRepository.save(any(MeterReading.class))).thenAnswer(inv -> {
            MeterReading saved = inv.getArgument(0);
            if (!history.contains(saved)) {
                history.add(saved);
            }
            return saved;
        });

        service.recordReading(meterId, LocalDate.of(2026, 5, 2), new BigDecimal("99634"), null);
        MeterReading afterOverflow = service.recordReading(
                meterId, LocalDate.of(2026, 5, 31), new BigDecimal("58.5"), null);

        assertThat(afterOverflow.getConsumptionDelta()).isEqualByComparingTo("424.500");
    }

    @Test
    void recordBatchForDateSavesAllNonNullReadingsAndUpdatesExistingForSameDate() {
        UUID waterId = UUID.randomUUID();
        UUID gasId = UUID.randomUUID();
        Meter water = meter(waterId, "Wasser Gesamt", MeterType.WATER, null);
        Meter gas = meter(gasId, "Gas", MeterType.GAS, null);

        List<MeterReading> waterHistory = new ArrayList<>();
        List<MeterReading> gasHistory = new ArrayList<>();

        when(meterRepository.findById(waterId)).thenReturn(Optional.of(water));
        when(meterRepository.findById(gasId)).thenReturn(Optional.of(gas));
        when(readingRepository.findByMeterIdOrderByReadingDateAsc(waterId)).thenReturn(waterHistory);
        when(readingRepository.findByMeterIdOrderByReadingDateAsc(gasId)).thenReturn(gasHistory);
        when(readingRepository.save(any(MeterReading.class))).thenAnswer(inv -> {
            MeterReading r = inv.getArgument(0);
            List<MeterReading> target = r.getMeterId().equals(waterId) ? waterHistory : gasHistory;
            if (!target.contains(r)) {
                target.add(r);
            }
            return r;
        });

        Map<UUID, BigDecimal> firstRow = new LinkedHashMap<>();
        firstRow.put(waterId, new BigDecimal("200"));
        firstRow.put(gasId, new BigDecimal("16626"));
        service.recordBatchReadings(LocalDate.of(2024, 7, 31), firstRow, "Monatsende Juli");

        Map<UUID, BigDecimal> secondRow = new LinkedHashMap<>();
        secondRow.put(waterId, new BigDecimal("206"));
        secondRow.put(gasId, new BigDecimal("16627"));
        List<MeterReading> savedBatch = service.recordBatchReadings(
                LocalDate.of(2024, 8, 31), secondRow, "Monatsende August");

        assertThat(savedBatch).hasSize(2);
        assertThat(waterHistory.get(1).getConsumptionDelta()).isEqualByComparingTo("6.000");
        assertThat(gasHistory.get(1).getConsumptionDelta()).isEqualByComparingTo("1.000");
    }

    @Test
    void checkPlausibilityDetectsLowerValueWhenNoOverflowThresholdConfigured() {
        UUID meterId = UUID.randomUUID();
        Meter meter = meter(meterId, "Wasser Gesamt", MeterType.WATER, null);
        MeterReading previous = new MeterReading();
        previous.setMeterId(meterId);
        previous.setReadingDate(LocalDate.of(2024, 7, 31));
        previous.setReadingValue(new BigDecimal("200"));

        when(meterRepository.findById(meterId)).thenReturn(Optional.of(meter));
        when(readingRepository.findByMeterIdOrderByReadingDateAsc(meterId)).thenReturn(List.of(previous));

        Optional<PlausibilityWarning> warning = service.checkPlausibility(
                meterId, LocalDate.of(2024, 8, 31), new BigDecimal("195"));

        assertThat(warning).isPresent();
        assertThat(warning.get().previousValue()).isEqualByComparingTo("200");
        assertThat(warning.get().enteredValue()).isEqualByComparingTo("195");
    }

    @Test
    void recordReadingRejectsNegativeValue() {
        UUID meterId = UUID.randomUUID();
        Meter meter = meter(meterId, "Wasser Gesamt", MeterType.WATER, null);
        when(meterRepository.findById(meterId)).thenReturn(Optional.of(meter));

        assertThatThrownBy(() -> service.recordReading(
                meterId, LocalDate.of(2024, 8, 31), new BigDecimal("-1"), null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("negative");
    }

    @Test
    void deleteReadingsForDateDeletesOnlyReadingsInTargetHouse() {
        UUID house1 = UUID.randomUUID();
        UUID house2 = UUID.randomUUID();
        UUID meter1Id = UUID.randomUUID();
        UUID meter2Id = UUID.randomUUID();
        LocalDate date = LocalDate.of(2026, 10, 31);

        Meter meter1 = meter(meter1Id, "Haus 1 Strom", MeterType.GRID_IMPORT, null);
        meter1.setHouseId(house1);
        Meter meter2 = meter(meter2Id, "Haus 2 Strom", MeterType.GRID_IMPORT, null);
        meter2.setHouseId(house2);

        MeterReading reading1 = new MeterReading();
        reading1.setMeterId(meter1Id);
        reading1.setReadingDate(date);
        reading1.setReadingValue(new BigDecimal("1000"));

        MeterReading reading2 = new MeterReading();
        reading2.setMeterId(meter2Id);
        reading2.setReadingDate(date);
        reading2.setReadingValue(new BigDecimal("2000"));

        when(readingRepository.findByReadingDate(date)).thenReturn(List.of(reading1, reading2));
        when(meterRepository.findById(meter1Id)).thenReturn(Optional.of(meter1));
        when(meterRepository.findById(meter2Id)).thenReturn(Optional.of(meter2));
        when(readingRepository.findByMeterIdOrderByReadingDateAsc(meter1Id)).thenReturn(List.of());

        service.deleteReadingsForDate(house1, date);

        org.mockito.Mockito.verify(readingRepository).delete(reading1);
        org.mockito.Mockito.verify(readingRepository, org.mockito.Mockito.never()).delete(reading2);
    }

    @Test
    void authoritativePhotoReadingOverridesDriftedShellyAutoSyncAndRecalibratesOffset() {
        UUID meterId = UUID.randomUUID();
        Meter export = meter(meterId, "Strom Einspeisung", MeterType.GRID_EXPORT, null);
        export.setDataSourceId(UUID.randomUUID());
        export.setSourceOffset(new BigDecimal("6242.999"));

        List<MeterReading> history = new ArrayList<>();
        when(meterRepository.findById(meterId)).thenReturn(Optional.of(export));
        when(readingRepository.findByMeterIdOrderByReadingDateAsc(meterId)).thenReturn(history);
        when(readingRepository.save(any(MeterReading.class))).thenAnswer(inv -> {
            MeterReading saved = inv.getArgument(0);
            if (!history.contains(saved)) {
                history.add(saved);
            }
            return saved;
        });

        service.recordReading(meterId, LocalDate.of(2026, 10, 31), new BigDecimal("25716.000"), "ODS-Import");
        service.recordReading(meterId, LocalDate.of(2026, 11, 30), new BigDecimal("25793.707"), "Auto-Sync: Shelly Pro 3EM");
        service.recordReading(meterId, LocalDate.of(2026, 12, 30), new BigDecimal("25867.148"), "Auto-Sync: Shelly Pro 3EM");
        service.recordReading(meterId, LocalDate.of(2026, 12, 31), new BigDecimal("25869.951"), "Auto-Sync: Shelly Pro 3EM");

        // Plausibility must NOT warn because 25783 >= 25716 (last authoritative reading)
        assertThat(service.checkPlausibility(meterId, LocalDate.of(2026, 12, 31), new BigDecimal("25783"))).isEmpty();

        // Official calibrated photo reading on 31.12.2026
        MeterReading saved = service.recordReading(
                meterId, LocalDate.of(2026, 12, 31), new BigDecimal("25783"), "OBIS 2.8.0 025783 kWh");

        assertThat(saved.getReadingValue()).isEqualByComparingTo("25783.000");
        assertThat(saved.getNotes()).isEqualTo("OBIS 2.8.0 025783 kWh");
        // Offset recalibrated: 6242.999 + (25783.000 - 25869.951) = 6156.048
        assertThat(export.getSourceOffset()).isEqualByComparingTo("6156.048");

        // Intermediate Auto-Sync readings scaled monotonically between 25716 and 25783 (no meter-reset spike!)
        assertThat(history).hasSize(4);
        assertThat(history.get(0).getReadingValue()).isEqualByComparingTo("25716.000");
        assertThat(history.get(1).getReadingValue()).isBetween(new BigDecimal("25716.000"), new BigDecimal("25783.000"));
        assertThat(history.get(2).getReadingValue()).isBetween(history.get(1).getReadingValue(), new BigDecimal("25783.000"));
        assertThat(history.get(3).getReadingValue()).isEqualByComparingTo("25783.000");

        BigDecimal totalDelta = history.get(1).getConsumptionDelta()
                .add(history.get(2).getConsumptionDelta())
                .add(history.get(3).getConsumptionDelta());
        assertThat(totalDelta).isEqualByComparingTo("67.000");
    }

    private Meter meter(UUID id, String name, MeterType type, BigDecimal overflowThreshold) {
        Meter meter = new Meter();
        meter.setId(id);
        meter.setName(name);
        meter.setType(type);
        meter.setOverflowThreshold(overflowThreshold);
        return meter;
    }
}


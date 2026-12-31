package de.in.mp.energy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Domain service for recording meter readings (individually or as a batch row
 * for a given date) and automatically recalculating consumption deltas across
 * the reading timeline of each meter.
 */
@Service
public class MeterReadingService {

    public static final String AUTO_SYNC_NOTE_PREFIX = "Auto-Sync:";
    private static final int DELTA_SCALE = 3;
    private static final int RATIO_SCALE = 12;

    public static boolean isAutoSyncNote(String notes) {
        return notes != null && notes.trim().startsWith(AUTO_SYNC_NOTE_PREFIX);
    }

    private final MeterReadingRepository readingRepository;
    private final MeterRepository meterRepository;

    public MeterReadingService(
            MeterReadingRepository readingRepository,
            MeterRepository meterRepository) {
        this.readingRepository = readingRepository;
        this.meterRepository = meterRepository;
    }

    @Transactional(readOnly = true)
    public List<MeterReading> findByMeter(UUID meterId) {
        return readingRepository.findByMeterIdOrderByReadingDateAsc(meterId);
    }

    @Transactional(readOnly = true)
    public List<MeterReading> findByDate(LocalDate date) {
        return readingRepository.findByReadingDate(date);
    }

    /**
     * Records or updates a single meter reading and recalculates deltas for this
     * meter's timeline.
     */
    @Transactional
    public MeterReading recordReading(
            UUID meterId, LocalDate readingDate, BigDecimal readingValue, String notes) {
        Meter meter = requireMeter(meterId);
        validateInput(readingDate, readingValue);

        List<MeterReading> timeline = new ArrayList<>(
                readingRepository.findByMeterIdOrderByReadingDateAsc(meterId));

        BigDecimal normalizedValue = readingValue.setScale(DELTA_SCALE, RoundingMode.HALF_UP);
        if (!isAutoSyncNote(notes)) {
            reconcileAutoSyncApproximations(meter, timeline, readingDate, normalizedValue);
        }

        MeterReading target = timeline.stream()
                .filter(existing -> existing.getReadingDate().equals(readingDate))
                .findFirst()
                .orElseGet(() -> {
                    MeterReading created = new MeterReading();
                    created.setMeterId(meterId);
                    created.setReadingDate(readingDate);
                    timeline.add(created);
                    return created;
                });

        target.setReadingValue(normalizedValue);
        target.setNotes(notes);

        recalculateTimelineDeltas(meter, timeline);
        return target;
    }

    /**
     * Spreadsheet-style batch entry: records or updates readings for all provided
     * meters at {@code readingDate} in one transaction (skipping {@code null}
     * values) and recalculates deltas.
     */
    @Transactional
    public List<MeterReading> recordBatchReadings(
            LocalDate readingDate, Map<UUID, BigDecimal> valuesByMeterId, String notes) {
        if (readingDate == null) {
            throw new IllegalArgumentException("Reading date is required");
        }
        if (valuesByMeterId == null || valuesByMeterId.isEmpty()) {
            return List.of();
        }

        List<MeterReading> savedReadings = new ArrayList<>();
        for (Map.Entry<UUID, BigDecimal> entry : valuesByMeterId.entrySet()) {
            BigDecimal value = entry.getValue();
            if (value != null) {
                savedReadings.add(recordReading(entry.getKey(), readingDate, value, notes));
            }
        }
        return savedReadings;
    }

    /**
     * Deletes all readings for a specific date and recalculates deltas for the
     * affected meters.
     */
    @Transactional
    public void deleteReadingsForDate(LocalDate readingDate) {
        deleteReadingsForDate(null, readingDate);
    }

    /**
     * Deletes readings on {@code readingDate} scoped to {@code houseId} (or all
     * houses when {@code houseId} is {@code null}) and recalculates deltas.
     */
    @Transactional
    public void deleteReadingsForDate(UUID houseId, LocalDate readingDate) {
        List<MeterReading> readingsOnDate = readingRepository.findByReadingDate(readingDate);
        for (MeterReading reading : readingsOnDate) {
            UUID meterId = reading.getMeterId();
            Meter meter = requireMeter(meterId);
            if (houseId != null && !houseId.equals(meter.getHouseId())) {
                continue;
            }
            readingRepository.delete(reading);
            List<MeterReading> remaining = new ArrayList<>(
                    readingRepository.findByMeterIdOrderByReadingDateAsc(meterId));
            remaining.removeIf(r -> r.getReadingDate().equals(readingDate));
            recalculateTimelineDeltas(meter, remaining);
        }
    }

    /**
     * Checks whether the entered value is lower than the preceding reading on
     * {@code meterId} without an overflow threshold.
     */
    @Transactional(readOnly = true)
    public Optional<PlausibilityWarning> checkPlausibility(
            UUID meterId, LocalDate readingDate, BigDecimal enteredValue) {
        if (readingDate == null || enteredValue == null) {
            return Optional.empty();
        }
        Meter meter = requireMeter(meterId);
        List<MeterReading> timeline = readingRepository.findByMeterIdOrderByReadingDateAsc(meterId);

        MeterReading previous = null;
        for (MeterReading candidate : timeline) {
            if (candidate.getReadingDate().isBefore(readingDate) && !isAutoSyncNote(candidate.getNotes())) {
                previous = candidate;
            }
        }

        if (previous != null
                && enteredValue.compareTo(previous.getReadingValue()) < 0
                && meter.getOverflowThreshold() == null) {
            return Optional.of(new PlausibilityWarning(
                    meterId,
                    meter.getName(),
                    previous.getReadingDate(),
                    previous.getReadingValue(),
                    enteredValue));
        }
        return Optional.empty();
    }

    /**
     * Computes the consumption delta between a previous reading and a current
     * reading, taking mechanical meter overflow or reset into account.
     */
    static BigDecimal computeDelta(Meter meter, BigDecimal previousValue, BigDecimal currentValue) {
        if (previousValue == null) {
            return null;
        }
        if (currentValue.compareTo(previousValue) >= 0) {
            return currentValue.subtract(previousValue).setScale(DELTA_SCALE, RoundingMode.HALF_UP);
        }
        BigDecimal threshold = meter.getOverflowThreshold();
        if (threshold != null && threshold.compareTo(previousValue) >= 0) {
            return threshold.subtract(previousValue)
                    .add(currentValue)
                    .setScale(DELTA_SCALE, RoundingMode.HALF_UP);
        }
        // Meter reset / replacement without overflow threshold: treat current reading as delta from 0
        return currentValue.setScale(DELTA_SCALE, RoundingMode.HALF_UP);
    }

    private void reconcileAutoSyncApproximations(
            Meter meter,
            List<MeterReading> timeline,
            LocalDate readingDate,
            BigDecimal targetValue) {
        timeline.sort(Comparator.comparing(MeterReading::getReadingDate));

        MeterReading existingOnDate = timeline.stream()
                .filter(r -> r.getReadingDate().equals(readingDate))
                .findFirst()
                .orElse(null);

        MeterReading prevAuth = null;
        for (MeterReading r : timeline) {
            if (r.getReadingDate().isBefore(readingDate) && !isAutoSyncNote(r.getNotes())) {
                prevAuth = r;
            }
        }

        List<MeterReading> precedingAutoSyncs = new ArrayList<>();
        for (MeterReading r : timeline) {
            if (r.getReadingDate().isBefore(readingDate)
                    && (prevAuth == null || r.getReadingDate().isAfter(prevAuth.getReadingDate()))
                    && isAutoSyncNote(r.getNotes())) {
                precedingAutoSyncs.add(r);
            }
        }

        BigDecimal offsetDelta = null;
        if (existingOnDate != null && isAutoSyncNote(existingOnDate.getNotes())) {
            offsetDelta = targetValue.subtract(existingOnDate.getReadingValue());
        } else if (existingOnDate == null && !precedingAutoSyncs.isEmpty()) {
            MeterReading lastAuto = precedingAutoSyncs.get(precedingAutoSyncs.size() - 1);
            if (lastAuto.getReadingValue().compareTo(targetValue) > 0) {
                offsetDelta = targetValue.subtract(lastAuto.getReadingValue());
            }
        }

        if (offsetDelta != null
                && offsetDelta.signum() != 0
                && meter.getDataSourceId() != null
                && meter.getType() != MeterType.WALLBOX_COMPANY
                && meter.getType() != MeterType.WALLBOX_PRIVATE) {
            BigDecimal currentOffset = meter.getSourceOffset() != null ? meter.getSourceOffset() : BigDecimal.ZERO;
            meter.setSourceOffset(currentOffset.add(offsetDelta).setScale(DELTA_SCALE, RoundingMode.HALF_UP));
            meterRepository.save(meter);
        }

        if (!precedingAutoSyncs.isEmpty()) {
            BigDecimal maxApprox = precedingAutoSyncs.stream()
                    .map(MeterReading::getReadingValue)
                    .max(Comparator.naturalOrder())
                    .orElse(targetValue);
            if (existingOnDate != null
                    && isAutoSyncNote(existingOnDate.getNotes())
                    && existingOnDate.getReadingValue().compareTo(maxApprox) > 0) {
                maxApprox = existingOnDate.getReadingValue();
            }

            if (maxApprox.compareTo(targetValue) > 0) {
                if (prevAuth != null && targetValue.compareTo(prevAuth.getReadingValue()) >= 0) {
                    BigDecimal startVal = prevAuth.getReadingValue();
                    BigDecimal approxSpan = maxApprox.subtract(startVal);
                    BigDecimal realSpan = targetValue.subtract(startVal);
                    for (MeterReading r : precedingAutoSyncs) {
                        if (approxSpan.signum() <= 0 || r.getReadingValue().compareTo(startVal) <= 0) {
                            r.setReadingValue(startVal.setScale(DELTA_SCALE, RoundingMode.HALF_UP));
                        } else {
                            BigDecimal ratio = r.getReadingValue().subtract(startVal)
                                    .divide(approxSpan, RATIO_SCALE, RoundingMode.HALF_UP);
                            BigDecimal scaled = startVal.add(realSpan.multiply(ratio))
                                    .setScale(DELTA_SCALE, RoundingMode.HALF_UP);
                            if (scaled.compareTo(startVal) < 0) {
                                scaled = startVal;
                            } else if (scaled.compareTo(targetValue) > 0) {
                                scaled = targetValue;
                            }
                            r.setReadingValue(scaled);
                        }
                    }
                } else {
                    BigDecimal shift = maxApprox.subtract(targetValue);
                    for (MeterReading r : precedingAutoSyncs) {
                        BigDecimal shifted = r.getReadingValue().subtract(shift)
                                .max(BigDecimal.ZERO)
                                .min(targetValue)
                                .setScale(DELTA_SCALE, RoundingMode.HALF_UP);
                        r.setReadingValue(shifted);
                    }
                }
            }
        }

        if (offsetDelta != null && offsetDelta.signum() != 0) {
            for (MeterReading r : timeline) {
                if (r.getReadingDate().isAfter(readingDate)) {
                    if (!isAutoSyncNote(r.getNotes())) {
                        break;
                    }
                    BigDecimal shifted = r.getReadingValue().add(offsetDelta)
                            .max(targetValue)
                            .setScale(DELTA_SCALE, RoundingMode.HALF_UP);
                    r.setReadingValue(shifted);
                }
            }
        }
    }

    private void recalculateTimelineDeltas(Meter meter, List<MeterReading> timeline) {
        timeline.sort(Comparator.comparing(MeterReading::getReadingDate));
        BigDecimal previousValue = null;
        for (MeterReading reading : timeline) {
            reading.setConsumptionDelta(computeDelta(meter, previousValue, reading.getReadingValue()));
            readingRepository.save(reading);
            previousValue = reading.getReadingValue();
        }
    }

    private void validateInput(LocalDate readingDate, BigDecimal readingValue) {
        if (readingDate == null) {
            throw new IllegalArgumentException("Reading date is required");
        }
        if (readingValue == null) {
            throw new IllegalArgumentException("Reading value is required");
        }
        if (readingValue.signum() < 0) {
            throw new IllegalArgumentException("Reading value must not be negative");
        }
    }

    private Meter requireMeter(UUID meterId) {
        return meterRepository.findById(meterId)
                .orElseThrow(() -> new IllegalArgumentException("Meter not found: " + meterId));
    }
}


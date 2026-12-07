package io.github.aravin_draj.qcommerce.inventory_service.locking;

public record ReservationResult(
        String strategyUsed,
        int retryAttempts
) {
    public static ReservationResult of(String strategyUsed) {
        return new ReservationResult(strategyUsed, 0);
    }

    public static ReservationResult of(String strategyUsed, int retryAttempts) {
        return new ReservationResult(strategyUsed, retryAttempts);
    }
}
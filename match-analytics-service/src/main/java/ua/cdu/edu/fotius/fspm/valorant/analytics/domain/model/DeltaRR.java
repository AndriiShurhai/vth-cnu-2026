package ua.cdu.edu.fotius.fspm.valorant.analytics.domain.model;

public record DeltaRR(int value) {
    public boolean isPositive() {
        return value > 0;
    }

    public boolean isNegative() {
        return value < 0;
    }
}

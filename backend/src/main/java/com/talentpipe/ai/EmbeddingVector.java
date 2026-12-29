package com.talentpipe.ai;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Immutable, unit L2-normalized embedding vector enforcing dimension, finiteness,
 * and positive-norm invariants so PostgreSQL cosine distance never produces {@code NaN}.
 */
public final class EmbeddingVector {

    private final float[] values;

    private EmbeddingVector(float[] normalizedValues) {
        this.values = normalizedValues;
    }

    public static EmbeddingVector of(List<Double> rawValues, int expectedDimensions) {
        Objects.requireNonNull(rawValues, "rawValues");
        validateDimensions(rawValues.size(), expectedDimensions);
        double[] buffer = toFiniteDoubles(rawValues);
        return fromFiniteDoubles(buffer);
    }

    public static EmbeddingVector of(float[] rawValues, int expectedDimensions) {
        Objects.requireNonNull(rawValues, "rawValues");
        validateDimensions(rawValues.length, expectedDimensions);
        double[] buffer = toFiniteDoubles(rawValues);
        return fromFiniteDoubles(buffer);
    }

    public int dimensions() {
        return values.length;
    }

    public float[] toArray() {
        return values.clone();
    }

    /** Formats validated finite floats as a PostgreSQL {@code vector} literal. */
    public String toPgVectorLiteral() {
        StringBuilder builder = new StringBuilder(values.length * 10);
        builder.append('[');
        for (int index = 0; index < values.length; index++) {
            if (index > 0) {
                builder.append(',');
            }
            builder.append(values[index]);
        }
        return builder.append(']').toString();
    }

    @Override
    public boolean equals(Object other) {
        return this == other
                || (other instanceof EmbeddingVector that && Arrays.equals(values, that.values));
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(values);
    }

    @Override
    public String toString() {
        return "EmbeddingVector[dimensions=" + values.length + "]";
    }

    private static void validateDimensions(int actual, int expected) {
        if (expected <= 0 || actual != expected) {
            throw new IllegalArgumentException(
                    "Expected " + expected + " embedding dimensions, got " + actual);
        }
    }

    private static double[] toFiniteDoubles(List<Double> rawValues) {
        double[] buffer = new double[rawValues.size()];
        for (int index = 0; index < rawValues.size(); index++) {
            Double element = rawValues.get(index);
            if (element == null || !Double.isFinite(element)) {
                throw new IllegalArgumentException("Embedding vector contains non-finite value");
            }
            buffer[index] = element;
        }
        return buffer;
    }

    private static double[] toFiniteDoubles(float[] rawValues) {
        double[] buffer = new double[rawValues.length];
        for (int index = 0; index < rawValues.length; index++) {
            float element = rawValues[index];
            if (!Float.isFinite(element)) {
                throw new IllegalArgumentException("Embedding vector contains non-finite value");
            }
            buffer[index] = element;
        }
        return buffer;
    }

    private static EmbeddingVector fromFiniteDoubles(double[] buffer) {
        double norm = computeNorm(buffer);
        if (norm <= 0.0) {
            throw new IllegalArgumentException("Embedding vector must have positive norm");
        }
        float[] normalized = new float[buffer.length];
        for (int index = 0; index < buffer.length; index++) {
            normalized[index] = (float) (buffer[index] / norm);
        }
        return new EmbeddingVector(normalized);
    }

    private static double computeNorm(double[] buffer) {
        double maxAbs = 0.0;
        for (double value : buffer) {
            double abs = Math.abs(value);
            if (abs > maxAbs) {
                maxAbs = abs;
            }
        }
        if (maxAbs == 0.0) {
            return 0.0;
        }
        double sumSquares = 0.0;
        for (double value : buffer) {
            double scaled = value / maxAbs;
            sumSquares += scaled * scaled;
        }
        return maxAbs * Math.sqrt(sumSquares);
    }
}

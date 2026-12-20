package io.github.anderson131a.landcore.domain;

/** Inclusive envelope; its area need not fit in a long for sparse regions. */
public record Box(long minX, long minZ, long maxX, long maxZ) {
    public Box {
        if (minX > maxX || minZ > maxZ) throw new IllegalArgumentException("inverted box");
    }

    public boolean overlaps(Box other) {
        return minX <= other.maxX && maxX >= other.minX && minZ <= other.maxZ && maxZ >= other.minZ;
    }

    Box enclosing(Box other) {
        return new Box(Math.min(minX, other.minX), Math.min(minZ, other.minZ),
                Math.max(maxX, other.maxX), Math.max(maxZ, other.maxZ));
    }
}

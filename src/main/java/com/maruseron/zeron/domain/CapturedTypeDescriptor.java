package com.maruseron.zeron.domain;

import java.util.Objects;

public record CapturedTypeDescriptor(int id, TypeDescriptor lowerBound, TypeDescriptor upperBound)
        implements TypeDescriptor {
    public CapturedTypeDescriptor {
        Objects.requireNonNull(lowerBound);
        Objects.requireNonNull(upperBound);
    }

    public static CapturedTypeDescriptor create(
            final int id, final TypeDescriptor lowerBound, final TypeDescriptor upperBound) {
        return new CapturedTypeDescriptor(id, lowerBound, upperBound);
    }

    @Override
    public String name() {
        return "capture#" + id;
    }

    @Override
    public String descriptor() {
        return "#" + id + ":" + lowerBound.descriptor() + ".." + upperBound.descriptor();
    }
}

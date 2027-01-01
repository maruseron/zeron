package com.maruseron.zeron.domain;

import com.maruseron.zeron.scan.Token;

import java.util.Objects;

public record Bind(
        Token name, int lvt, TypeDescriptor type, Width width, boolean isInit, BindingMutability mutability) {

    public Bind init() {
        return new Bind(name, lvt, type, width, true, mutability);
    }

    public Bind withType(final TypeDescriptor type) {
        return new Bind(name, lvt, type, width, isInit, mutability);
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Bind b)) return false;

        return name.equals(b.name);
    }

    @Override
    public int hashCode() {
        int result = Objects.hashCode(name);
        result = 31 * result + lvt;
        result = 31 * result + Objects.hashCode(type);
        result = 31 * result + Objects.hashCode(width);
        result = 31 * result + Boolean.hashCode(isInit);
        result = 31 * result + Objects.hashCode(mutability);
        return result;
    }

    @Override
    public String toString() {
        return "{ type: " + type + ", mutability: " + mutability + " }";
    }
}

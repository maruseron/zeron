package com.maruseron.zeron.verify;

/**
 * The closed set of scalar types the fact IR can describe. Type and null facts stay in the flow
 * layer; this enum only classifies scalar terms and comparison atoms.
 */
public enum ScalarType {
    INT,
    LONG,
    BOOLEAN,
    STRING
}

package com.binhlaig.pos.factory.costing;

/** Thrown before mutation, or propagated immediately out of a failed transaction. */
public class CostingReferencedException extends RuntimeException {
    public CostingReferencedException() {
        super("Costing is referenced by Receiving or stock history and cannot be permanently deleted. Use archive to hide it while preserving history.");
    }
}

package com.commercecore.inventory.application;

public class ReservationIdentityConflictException extends RuntimeException {
    public ReservationIdentityConflictException() {
        super("Reservation identity was reused with conflicting data or was cancelled");
    }
}

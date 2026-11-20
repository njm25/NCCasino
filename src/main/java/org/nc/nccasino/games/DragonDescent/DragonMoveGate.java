package org.nc.nccasino.games.DragonDescent;

/**
 * Allows one move per floor of a descent.
 *
 * <p>A move reveals its whole row at once, and its result is only counted
 * half a second later. The board's own click lock is released by animation
 * timers that know nothing about that pending move, and on the last floor the
 * floor number never advances, so the lock alone let a second click on the
 * same, already revealed floor be counted as another cleared floor.
 */
final class DragonMoveGate {

    /** The floor (1-based) of the last accepted move; 0 before the first. */
    private int acceptedFloor;

    /** Whether a move on {@code floor} may still be made. */
    boolean allows(int floor) {
        return floor > acceptedFloor;
    }

    /** Records the move made on {@code floor}; no further move on it is allowed. */
    void accept(int floor) {
        acceptedFloor = Math.max(acceptedFloor, floor);
    }

    /** A new descent starts again from the first floor. */
    void reset() {
        acceptedFloor = 0;
    }
}

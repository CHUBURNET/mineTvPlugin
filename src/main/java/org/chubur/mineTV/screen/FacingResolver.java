package org.chubur.mineTV.screen;

import org.chubur.mineTV.protocol.type.Facing;

/** Determines the picture side of a new screen from the creator's position (PLUGIN_PROMPT §4). */
public final class FacingResolver {

    private FacingResolver() {
    }

    /**
     * For a vertical plane the picture faces the half-space the player stands in; for a horizontal
     * plane it faces {@code UP} if the player's eyes are above the plane, otherwise {@code DOWN}.
     * When several axes are one block thick (e.g. a 1×N column or 1×1), the thin axis along which
     * the player is farthest from the centre is taken as the plane normal.
     *
     * @param box  screen box (must be flat)
     * @param eyeX player eye x
     * @param eyeY player eye y
     * @param eyeZ player eye z
     * @return the facing
     */
    public static Facing resolve(Cuboid box, double eyeX, double eyeY, double eyeZ) {
        double rx = eyeX - box.centerX();
        double ry = eyeY - box.centerY();
        double rz = eyeZ - box.centerZ();
        double best = -1;
        Facing result = Facing.UP;
        if (box.sizeY() == 1) {
            best = Math.abs(ry);
            result = ry >= 0 ? Facing.UP : Facing.DOWN;
        }
        if (box.sizeX() == 1 && Math.abs(rx) > best) {
            best = Math.abs(rx);
            result = rx >= 0 ? Facing.EAST : Facing.WEST;
        }
        if (box.sizeZ() == 1 && Math.abs(rz) > best) {
            result = rz >= 0 ? Facing.SOUTH : Facing.NORTH;
        }
        return result;
    }

    /**
     * Default picture rotation at creation (PROTOCOL.md §11.1). Vertical screens get 0. On a
     * horizontal screen the picture's top edge points away from the creator, along the compass
     * direction they were looking. Rotation 0 there means "top points north"; each step turns 90°
     * clockwise as seen from the facing side: N, E, S, W for {@code UP} and, mirrored because it is
     * seen from below, N, W, S, E for {@code DOWN}.
     *
     * @param facing picture side
     * @param yaw    creator's yaw in Minecraft degrees (0 = south, 90 = west, 180 = north, -90 = east)
     * @return rotation 0..3
     */
    public static int defaultRotation(Facing facing, float yaw) {
        // 0 = south, 1 = west, 2 = north, 3 = east
        int look = Math.floorMod(Math.round(yaw / 90f), 4);
        return switch (facing) {
            case UP -> switch (look) {
                case 2 -> 0;  // north
                case 3 -> 1;  // east
                case 0 -> 2;  // south
                default -> 3; // west
            };
            case DOWN -> switch (look) {
                case 2 -> 0;  // north
                case 1 -> 1;  // west
                case 0 -> 2;  // south
                default -> 3; // east
            };
            case NORTH, SOUTH, EAST, WEST -> 0;
        };
    }

    /**
     * Width and height of the picture rectangle for limit checks: for walls the horizontal extent
     * and the vertical extent, for floors/ceilings the x and z extents.
     *
     * @param box    screen box
     * @param facing facing
     * @return {@code [width, height]}
     */
    public static int[] pictureSize(Cuboid box, Facing facing) {
        return switch (facing) {
            case UP, DOWN -> new int[] {box.sizeX(), box.sizeZ()};
            case NORTH, SOUTH -> new int[] {box.sizeX(), box.sizeY()};
            case EAST, WEST -> new int[] {box.sizeZ(), box.sizeY()};
        };
    }
}

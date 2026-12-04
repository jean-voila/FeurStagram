package com.feurstagram.extension;

/** Feurstagram-only release identity; never changes Instagram's package or wire version. */
final class ReleaseVersion {

    private ReleaseVersion() {}

    /**
     * The release a build of Instagram {@code base} is published as: the base
     * itself, or the base plus a revision number when a new Feurstagram release
     * went out on an Instagram base that already had one ("457.0.0.55.73.1").
     */
    static String forInstagram(String base) {
        if (base == null) return null;
        switch (base) {
            case "455.0.0.51.72": return "455.0.0.51.72.1";
            case "457.0.0.55.73": return "457.0.0.55.73.1";
            // Other bases keep their normal release identity until revised.
            default: return base;
        }
    }
}

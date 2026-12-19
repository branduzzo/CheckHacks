package me.branduzzo.checkHacks;

public final class ProbeEvaluator {
    private ProbeEvaluator() {}

    public static HackResult evaluate(DetectionMode mode, String key, String fallback,
                                      String response, boolean protectedKeybind) {
        if (response.isEmpty()) return HackResult.NOT_DETECTED;
        boolean keyMatches = response.equalsIgnoreCase(key);
        if (response.length() == key.length() + 1
                && response.regionMatches(true, 0, key, 0, key.length())
                && Character.isLetter(response.charAt(key.length()))) return HackResult.NOT_DETECTED;
        boolean fallbackMatches = response.regionMatches(true, 0, fallback, 0, fallback.length());
        return switch (mode) {
            case METEOR -> !keyMatches && fallbackMatches ? HackResult.NOT_DETECTED : HackResult.DETECTED;
            case TRANSLATE -> fallbackMatches ? HackResult.NOT_DETECTED
                    : keyMatches ? HackResult.PROTECTED : HackResult.DETECTED;
            case KEYBIND -> keyMatches ? (protectedKeybind ? HackResult.PROTECTED : HackResult.NOT_DETECTED)
                    : HackResult.DETECTED;
        };
    }
}

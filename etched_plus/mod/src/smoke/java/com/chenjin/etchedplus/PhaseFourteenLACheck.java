package com.chenjin.etchedplus;

import com.chenjin.etchedplus.client.Timeline;
import com.google.gson.JsonParseException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;

public final class PhaseFourteenLACheck {
    private static String base(String events) {
        String key = "[[0,0,\"linear\"],[1,1,\"linear\"]]";
        return "{\"duration\":20,\"disc_diameter_px\":10,\"tracks\":{"
                + "\"disc_drop_px\":" + key + ","
                + "\"disc_rpm\":" + key + ","
                + "\"arm_yaw_deg\":" + key + ","
                + "\"arm_lift_deg\":" + key + ","
                + "\"groove_progress\":" + key + ","
                + "\"glow\":" + key + ","
                + "\"label_alpha\":" + key
                + "},\"events\":" + events + "}";
    }

    private static void expectReject(String label, String json) {
        try {
            Timeline.parse(new StringReader(json));
            throw new AssertionError("Expected rejection: " + label);
        } catch (JsonParseException expected) {
            // ok
        }
    }

    public static void main(String[] args) throws Exception {
        Path defaultTimeline = Path.of("src/main/resources/assets/etched_plus/etching_anim/etch.json");
        try (var reader = Files.newBufferedReader(defaultTimeline)) {
            Timeline t = Timeline.parse(reader);
            if (t.events().size() != 9) throw new AssertionError("Unexpected default event count: " + t.events().size());
        }

        // Valid minimal one-shot and ranged events
        Timeline.parse(new StringReader(base("[{\"t\":0.5,\"sound\":\"minecraft:block.note_block.harp\",\"volume\":1.0,\"pitch\":1.0}]")));
        Timeline.parse(new StringReader(base("[{\"t\":1.0,\"until\":5.0,\"particles\":\"etch_spark\",\"rate_per_s\":20}]")));

        // Rejected event cases (L06)
        expectReject("missing events", base("null"));
        expectReject("event not object", base("[1]"));
        expectReject("negative t", base("[{\"t\":-0.1,\"sound\":\"x:y\"}]"));
        expectReject("t past duration", base("[{\"t\":20.1,\"sound\":\"x:y\"}]"));
        expectReject("ranged missing until", base("[{\"t\":1.0,\"particles\":\"etch_spark\",\"rate_per_s\":10}]"));
        expectReject("until before t", base("[{\"t\":5.0,\"until\":2.0,\"preview_audio\":true}]"));
        expectReject("until past duration", base("[{\"t\":1.0,\"until\":25.0,\"preview_audio\":true}]"));
        expectReject("negative rate", base("[{\"t\":1.0,\"until\":2.0,\"particles\":\"etch_spark\",\"rate_per_s\":-1}]"));
        expectReject("excessive rate", base("[{\"t\":1.0,\"until\":2.0,\"particles\":\"etch_spark\",\"rate_per_s\":201}]"));
        expectReject("excessive volume", base("[{\"t\":1.0,\"sound\":\"x:y\",\"volume\":5.0}]"));
        expectReject("negative volume", base("[{\"t\":1.0,\"sound\":\"x:y\",\"volume\":-0.1}]"));
        expectReject("zero pitch", base("[{\"t\":1.0,\"sound\":\"x:y\",\"pitch\":0.0}]"));
        expectReject("excessive pitch", base("[{\"t\":1.0,\"sound\":\"x:y\",\"pitch\":5.0}]"));
        expectReject("oversized sound id", base("[{\"t\":1.0,\"sound\":\"" + "a".repeat(129) + "\"}]"));

        var tooMany = new StringBuilder("[");
        for (int i = 0; i < 65; i++) {
            if (i > 0) tooMany.append(',');
            tooMany.append("{\"t\":0,\"pop\":true}");
        }
        tooMany.append(']');
        expectReject("too many events", base(tooMany.toString()));

        System.out.println("PhaseFourteenLACheck OK");
    }
}

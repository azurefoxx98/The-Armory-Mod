package me.ladypaladra.thearmorymod.dice;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The pictures the dice code puts on models by name while the game runs, against the list the jar carries for the
 * release build.
 *
 * <p>No asset file pairs a resting die with its red picture, or a number tile with its Favour picture: the code swaps
 * them in. The release build stores every model picture at its smallest and renames or deletes what no asset file
 * names, so it reads {@code texture-pairs.json} to learn these pairs and keep their names. A pair missing from that
 * list draws nothing in a release jar, while every test and test build still shows it, which is how the thrown dice of
 * 1.26.0 and 1.27.0 went invisible. When this test fails, it writes the list the code needs to
 * {@code build/texture-pairs.json}, which replaces the one in the resources.</p>
 */
class TexturePairsTest {

    private static final String RESOURCE = "/texture-pairs.json";

    @Test
    void theReleaseListHoldsEveryPictureTheCodeSwapsIn() throws IOException {
        JsonObject expected = expected();
        JsonObject shipped;
        try (InputStream in = TexturePairsTest.class.getResourceAsStream(RESOURCE)) {
            shipped = in != null ? JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getAsJsonObject() : new JsonObject();
        }
        if (!sets(expected).equals(sets(shipped))) {
            Path out = Path.of("build", "texture-pairs.json");
            Files.createDirectories(out.getParent());
            Files.writeString(out, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
                    .toJson(expected) + "\n", StandardCharsets.UTF_8);
        }
        assertEquals(sets(expected), sets(shipped), "src/main/resources" + RESOURCE
                + " is not the list the code needs; the right one is in build/texture-pairs.json");
    }

    /**
     * Two sets: every die model with every colour's picture and its dark copy, and every number tile with every band's
     * picture in every die light.
     */
    private static JsonObject expected() throws IOException {
        DiceCatalog catalog = DiceCatalog.load();
        TreeSet<String> dieModels = new TreeSet<>();
        for (DieShape shape : catalog.shapes().values()) {
            dieModels.add(modelFile("Armory_Dice/" + shape.flyingModel()));
            for (DieShape.Face face : shape.faces()) {
                dieModels.add(modelFile("Armory_Dice/Rest/" + face.restModel()));
            }
        }
        TreeSet<String> diePictures = new TreeSet<>();
        TreeSet<String> lights = new TreeSet<>();
        for (DieColour colour : catalog.colours().values()) {
            diePictures.add(colour.texture());
            diePictures.add(colour.darkTexture());
            lights.add(colour.light());
        }
        TreeSet<String> numberModels = new TreeSet<>();
        for (char digit = '0'; digit <= '9'; digit++) {
            numberModels.add(modelFile("Armory_Dice/Number/Armory_Dice_Number_" + digit));
        }
        TreeSet<String> numberPictures = new TreeSet<>();
        for (RollBand band : RollBand.values()) {
            for (String light : lights) {
                numberPictures.add(band.numberTexture(light));
            }
        }
        for (String picture : concat(diePictures, numberPictures)) {
            assertNotNull(TexturePairsTest.class.getResource("/Common/" + picture), "no picture " + picture);
        }

        JsonObject root = new JsonObject();
        root.addProperty("about", "Pictures the plugin puts on models by name while the game runs. Every model of a "
                + "set may wear every picture of the set. The release build reads this list so that it keeps these "
                + "names when it stores the mod's pictures at their smallest.");
        JsonArray sets = new JsonArray();
        sets.add(set(DiceCatalog.RESOURCE.substring(1), dieModels, diePictures));
        sets.add(set(null, numberModels, numberPictures));
        root.add("sets", sets);
        return root;
    }

    /**
     * The model file a model asset draws, read from the asset under {@code Server/Models/}.
     */
    private static String modelFile(String asset) throws IOException {
        String path = "/Server/Models/" + asset + ".json";
        try (InputStream in = TexturePairsTest.class.getResourceAsStream(path)) {
            assertNotNull(in, "no model asset " + path);
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8))
                    .getAsJsonObject().get("Model").getAsString();
        }
    }

    private static JsonObject set(String source, TreeSet<String> models, TreeSet<String> pictures) {
        JsonObject set = new JsonObject();
        if (source != null) {
            set.addProperty("source", source);
        } else {
            set.add("source", null);
        }
        JsonArray m = new JsonArray();
        models.forEach(m::add);
        set.add("models", m);
        JsonArray p = new JsonArray();
        pictures.forEach(p::add);
        set.add("pictures", p);
        return set;
    }

    /**
     * The sets as comparable values, so the file's layout and the order of its entries never matter.
     */
    private static Set<Map<String, Object>> sets(JsonObject root) {
        Set<Map<String, Object>> out = new HashSet<>();
        JsonArray sets = root.getAsJsonArray("sets");
        if (sets == null) {
            return out;
        }
        for (JsonElement element : sets) {
            JsonObject set = element.getAsJsonObject();
            Map<String, Object> entry = new LinkedHashMap<>();
            JsonElement source = set.get("source");
            entry.put("source", source == null || source.isJsonNull() ? null : source.getAsString());
            entry.put("models", strings(set.getAsJsonArray("models")));
            entry.put("pictures", strings(set.getAsJsonArray("pictures")));
            out.add(entry);
        }
        return out;
    }

    private static TreeSet<String> strings(JsonArray array) {
        TreeSet<String> out = new TreeSet<>();
        if (array != null) {
            array.forEach(e -> out.add(e.getAsString()));
        }
        return out;
    }

    private static List<String> concat(TreeSet<String> a, TreeSet<String> b) {
        List<String> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }
}

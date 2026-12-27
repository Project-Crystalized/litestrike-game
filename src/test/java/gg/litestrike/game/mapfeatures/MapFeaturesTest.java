package gg.litestrike.game.mapfeatures;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

public class MapFeaturesTest {

	@Test
	void death_barrier_y_is_optional() {
		JsonObject json = JsonParser.parseString(
				"{\"map_name\":\"test\",\"map_features\":{}}").getAsJsonObject();
		assertNull(new MapFeatures(json, null).death_barrier_y);
	}

	@Test
	void death_barrier_y_reads_integer() {
		JsonObject json = JsonParser.parseString(
				"{\"map_name\":\"test\",\"map_features\":{\"death_barrier_y\":48}}").getAsJsonObject();
		assertEquals(48, new MapFeatures(json, null).death_barrier_y);
	}
}

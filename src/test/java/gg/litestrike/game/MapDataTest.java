package gg.litestrike.game;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

import com.google.gson.JsonParser;

public class MapDataTest {

	@Test
	void parse_coords_reads_three_floats() {
		assertArrayEquals(new double[] { 1.0, 2.0, 3.0 },
				MapData.parseCoords(JsonParser.parseString("[1, 2, 3]")));
	}

	@Test
	void parse_coords_handles_negatives_and_decimals() {
		assertArrayEquals(new double[] { -12.5, 0.0, 64.25 },
				MapData.parseCoords(JsonParser.parseString("[-12.5, 0, 64.25]")));
	}

	@Test
	void parse_death_barrier_y_is_optional() {
		assertNull(MapData.parseDeathBarrierY(JsonParser.parseString("{}").getAsJsonObject()));
	}

	@Test
	void parse_death_barrier_y_reads_integer() {
		assertEquals(42, MapData.parseDeathBarrierY(JsonParser.parseString("{\"death_barrier_y\": 42}").getAsJsonObject()));
		assertEquals(-12, MapData.parseDeathBarrierY(JsonParser.parseString("{\"death_barrier_y\": -12}").getAsJsonObject()));
	}
}
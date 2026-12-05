package sample.atriasoft.ege;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.atriasoft.ege.Ege;
import org.atriasoft.ege.map.MapVoxel;
import org.atriasoft.etk.Uri;
import org.atriasoft.gale.Gale;
import org.atriasoft.gale.render.ShaderDialect;
import org.atriasoft.gale.render.ShaderProgram;
import org.atriasoft.gale.render.nil.NullDevice;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import sample.atriasoft.ege.loxelEngine.MainLoxelEnginePerso;

/**
 * The program the voxel map of ege draws its chunks with (lot R4.3i review): it named {@code DATA:basicMaterial.vert/.frag}, whose
 * only copy the port of the samples deleted, and nothing called {@code MapVoxel.init()} to notice. The application's DATA is the
 * loxel sample's, where the native program is: it must be found and load on the null device.
 */
class MapVoxelProgramTest {
	@BeforeAll
	static void application() {
		Gale.init();
		Ege.init();
		Uri.setGroup("DATA", "data");
		Uri.setApplication(MainLoxelEnginePerso.class, "resources/testDataLoxelEngine");
	}

	@Test
	void theVoxelMapProgramIsNativeAndLoadsOnTheNullDevice() {
		assertTrue(MapVoxel.MATERIAL_VERTEX.exist(), "the vertex stage the chunks name: " + MapVoxel.MATERIAL_VERTEX);
		assertTrue(MapVoxel.MATERIAL_FRAGMENT.exist(), "the fragment stage the chunks name: " + MapVoxel.MATERIAL_FRAGMENT);
		final NullDevice device = new NullDevice();
		final ShaderProgram program = device.loadProgram(MapVoxel.MATERIAL_VERTEX, MapVoxel.MATERIAL_FRAGMENT);
		assertEquals(ShaderDialect.NATIVE, program.reflection().dialect(), "a native program: the chunks are drawn through the render API");
		device.destroyLater(program);
	}

	@Test
	void theLegacyProgramTheVoxelMapNamedIsGone() {
		assertFalse(new Uri("DATA", "basicMaterial.vert").exist(), "the legacy copy was deleted: nothing may name it again");
	}
}

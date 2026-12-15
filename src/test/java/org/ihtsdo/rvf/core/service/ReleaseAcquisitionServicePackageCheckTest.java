package org.ihtsdo.rvf.core.service;

import org.ihtsdo.otf.resourcemanager.ResourceManager;
import org.ihtsdo.rvf.core.service.config.ReleasePackageZipLimits;
import org.ihtsdo.rvf.core.service.config.ValidationJobResourceConfig;
import org.ihtsdo.rvf.core.service.config.ValidationRunConfig;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedConstruction;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockConstruction;
import static org.mockito.Mockito.when;

class ReleaseAcquisitionServicePackageCheckTest {

	private static final int MB = 1024 * 1024;

	@TempDir
	File tempDir;

	private final ReleaseAcquisitionService service = new ReleaseAcquisitionService(null, null, null, null, null,
			new ReleasePackageZipLimits(10L * MB, 100, 100));

	@Test
	void acceptsAPackageWithinTheLimits() throws IOException {
		File zip = zip("SnomedCT_Test.zip", "sct2_Concept_Delta_INT_20260101.txt", "id\teffectiveTime\n".repeat(1000).getBytes());

		service.checkUserPackageWithinLimits(zip);
	}

	@Test
	void rejectsAZipBomb() throws IOException {
		File zip = zip("SnomedCT_Bomb.zip", "sct2_Concept_Delta_INT_20260101.txt", new byte[5 * MB]);

		IOException e = assertThrows(IOException.class, () -> service.checkUserPackageWithinLimits(zip));

		assertTrue(e.getMessage().startsWith("The release package SnomedCT_Bomb.zip was rejected: Compression ratio"), e.getMessage());
	}

	@Test
	void closesTheManifestStreamWhenThePackageIsRejected() throws IOException {
		File bomb = zip("SnomedCT_Bomb.zip", "sct2_Concept_Delta_INT_20260101.txt", new byte[5 * MB]);
		TrackedStream packageInput = new TrackedStream(Files.readAllBytes(bomb.toPath()));
		TrackedStream manifestInput = new TrackedStream("<manifest/>".getBytes());
		ValidationJobResourceConfig jobResourceConfig = mock(ValidationJobResourceConfig.class);
		when(jobResourceConfig.isUseCloud()).thenReturn(false);
		ReleaseAcquisitionService downloader = new ReleaseAcquisitionService(null, jobResourceConfig, null, null, null,
				new ReleasePackageZipLimits(10L * MB, 100, 100));
		ValidationRunConfig config = new ValidationRunConfig();
		config.setRunId(System.nanoTime());
		config.setProspectiveFileFullPath("jobs/SnomedCT_Bomb.zip");
		config.setManifestFileFullPath("jobs/manifest.xml");

		try (MockedConstruction<ResourceManager> ignored = mockConstruction(ResourceManager.class, (resourceManager, context) ->
				when(resourceManager.readResourceStreamOrNullIfNotExists(anyString())).thenAnswer(invocation ->
						invocation.getArgument(0, String.class).endsWith(".zip") ? packageInput : manifestInput))) {
			assertThrows(IOException.class, () -> downloader.downloadProspectiveFiles(config));
		} finally {
			if (config.getLocalProspectiveFile() != null) {
				Files.deleteIfExists(config.getLocalProspectiveFile().toPath());
				Files.deleteIfExists(config.getLocalProspectiveFile().getParentFile().toPath());
			}
		}

		assertTrue(packageInput.closed, "the package stream must be closed");
		assertTrue(manifestInput.closed, "the manifest stream must be closed even though the package was rejected");
	}

	private static class TrackedStream extends ByteArrayInputStream {
		private boolean closed;

		TrackedStream(byte[] content) {
			super(content);
		}

		@Override
		public void close() throws IOException {
			closed = true;
			super.close();
		}
	}

	private File zip(String name, String entryName, byte[] content) throws IOException {
		File zip = new File(tempDir, name);
		try (ZipOutputStream out = new ZipOutputStream(new FileOutputStream(zip))) {
			out.putNextEntry(new ZipEntry(entryName));
			out.write(content);
			out.closeEntry();
		}
		return zip;
	}
}

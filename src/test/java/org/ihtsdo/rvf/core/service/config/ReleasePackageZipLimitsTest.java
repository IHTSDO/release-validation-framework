package org.ihtsdo.rvf.core.service.config;

import org.ihtsdo.otf.utils.ZipExtractionLimits;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ReleasePackageZipLimitsTest {

	private final ReleasePackageZipLimits limits = new ReleasePackageZipLimits(1000, 10, 100);

	@Test
	void userPackagesGetTheFullLimits() {
		assertEquals(new ZipExtractionLimits(1000, 10, 100), limits.forUserPackage());
	}

	@Test
	void trustedPackagesHaveNoLimits() {
		assertEquals(Long.MAX_VALUE, ReleasePackageZipLimits.NONE.maxTotalBytes());
		assertEquals(Integer.MAX_VALUE, ReleasePackageZipLimits.NONE.maxEntries());
		assertFalse(ReleasePackageZipLimits.NONE.isCompressionRatioChecked());
	}
}

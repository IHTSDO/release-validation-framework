package org.ihtsdo.rvf.core.service.config;

import org.ihtsdo.otf.utils.ZipExtractionLimits;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Limits for the prospective package downloaded for a validation, which guard against zip bombs.
 * Published releases (from the release store, the Module Storage Coordinator or uploaded through the API) are trusted
 * and are not checked.
 */
@Component
public class ReleasePackageZipLimits {

	/**
	 * No limits, for trusted packages: published releases and the mysql binary archives RVF makes from them.
	 * The default limits of ZipFileUtils would cap these at 10GB, which the largest editions exceed.
	 */
	public static final ZipExtractionLimits NONE = new ZipExtractionLimits(Long.MAX_VALUE, Integer.MAX_VALUE, 0);

	private final ZipExtractionLimits userPackageLimits;

	public ReleasePackageZipLimits(@Value("${rvf.release.zip.max-uncompressed-bytes}") long maxUncompressedBytes,
			@Value("${rvf.release.zip.max-entries}") int maxEntries,
			@Value("${rvf.release.zip.max-compression-ratio}") double maxCompressionRatio) {
		this.userPackageLimits = new ZipExtractionLimits(maxUncompressedBytes, maxEntries, maxCompressionRatio);
	}

	/**
	 * Limits for the prospective package a user supplied for a validation.
	 */
	public ZipExtractionLimits forUserPackage() {
		return userPackageLimits;
	}
}

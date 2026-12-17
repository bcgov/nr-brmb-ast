/**
 * Copyright (c) 2026,
 * Government of British Columbia,
 * Canada
 *
 * All rights reserved.
 * This information contained herein may not be used in whole or in part
 * without the express written consent of the Government of British
 * Columbia, Canada.
 */
package ca.bc.gov.srm.farm.util;

import java.util.regex.Pattern;

import ca.bc.gov.srm.farm.configuration.ConfigurationKeys;
import ca.bc.gov.srm.farm.configuration.ConfigurationUtility;


/**
 * Works out the application version to show and to save with calculated scenarios.
 *
 * <p>The build stamps the image with its TAG, e.g. 3.2.0-rc.2, so that non-production
 * environments show exactly which build is deployed. The same image is promoted to
 * production without a rebuild, so production drops the release candidate suffix and
 * shows 3.2.0.
 */
public final class ApplicationVersionUtils {

  /** Value of the environment.name preference in production. */
  public static final String PRODUCTION_ENVIRONMENT = "prod";

  /** A release candidate suffix such as -rc.2 at the end of a version. */
  private static final Pattern RELEASE_CANDIDATE_SUFFIX = Pattern.compile("-rc\\.\\d+$");


  private ApplicationVersionUtils() {
    // Utility class
  }


  /**
   * The version for the current environment: the stamped application version, without
   * its release candidate suffix in production.
   *
   * @return  The version to show and save.
   */
  public static String getDisplayVersion() {
    ConfigurationUtility config = ConfigurationUtility.getInstance();
    String version = config.getValue(ConfigurationKeys.APPLICATION_VERSION);
    String environment = config.getValue(ConfigurationKeys.ENVIRONMENT_NAME);

    return toDisplayVersion(version, environment);
  }


  /**
   * The full stamped version, e.g. 3.2.0-rc.2, when the current environment shows a shorter one
   * (production), so the screen can offer it as a hover hint.
   *
   * @return  The full stamped version, or null when the displayed version is already the full one.
   */
  public static String getFullVersionHint() {
    ConfigurationUtility config = ConfigurationUtility.getInstance();
    String version = config.getValue(ConfigurationKeys.APPLICATION_VERSION);
    String environment = config.getValue(ConfigurationKeys.ENVIRONMENT_NAME);

    return toFullVersionHint(version, environment);
  }


  /**
   * The full stamped version when the environment shows a shorter one, otherwise null.
   *
   * @param   version      The stamped application version, e.g. 3.2.0-rc.2.
   * @param   environment  The environment name, e.g. prod.
   *
   * @return  The full stamped version when it differs from the displayed version, otherwise null.
   */
  public static String toFullVersionHint(final String version, final String environment) {
    if (version == null || version.equals(toDisplayVersion(version, environment))) {
      return null;
    }

    return version;
  }


  /**
   * Removes the release candidate suffix when the environment is production.
   *
   * @param   version      The stamped application version, e.g. 3.2.0-rc.2.
   * @param   environment  The environment name, e.g. prod.
   *
   * @return  The version without its release candidate suffix in production, otherwise unchanged.
   */
  public static String toDisplayVersion(final String version, final String environment) {
    if (version == null || !PRODUCTION_ENVIRONMENT.equalsIgnoreCase(environment)) {
      return version;
    }

    return RELEASE_CANDIDATE_SUFFIX.matcher(version).replaceFirst("");
  }

}

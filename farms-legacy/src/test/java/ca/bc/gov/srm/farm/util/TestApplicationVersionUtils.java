package ca.bc.gov.srm.farm.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

public class TestApplicationVersionUtils {

  @Test
  public void productionDropsReleaseCandidateSuffix() {
    assertEquals("3.2.0", ApplicationVersionUtils.toDisplayVersion("3.2.0-rc.2", "prod"));
    assertEquals("3.1.1", ApplicationVersionUtils.toDisplayVersion("3.1.1-rc.10", "prod"));
    assertEquals("3.2.0", ApplicationVersionUtils.toDisplayVersion("3.2.0-rc.2", "PROD"));
  }

  @Test
  public void productionLeavesOtherVersionsAlone() {
    assertEquals("3.2.0", ApplicationVersionUtils.toDisplayVersion("3.2.0", "prod"));
    assertEquals("local", ApplicationVersionUtils.toDisplayVersion("local", "prod"));
    assertEquals("3.2.0-rc1", ApplicationVersionUtils.toDisplayVersion("3.2.0-rc1", "prod"));
    assertEquals("3.2.0-rc.2-x", ApplicationVersionUtils.toDisplayVersion("3.2.0-rc.2-x", "prod"));
  }

  @Test
  public void otherEnvironmentsKeepTheSuffix() {
    assertEquals("3.2.0-rc.2", ApplicationVersionUtils.toDisplayVersion("3.2.0-rc.2", "dev"));
    assertEquals("3.2.0-rc.2", ApplicationVersionUtils.toDisplayVersion("3.2.0-rc.2", "dlvr"));
    assertEquals("3.2.0-rc.2", ApplicationVersionUtils.toDisplayVersion("3.2.0-rc.2", "test"));
    assertEquals("3.2.0-rc.2", ApplicationVersionUtils.toDisplayVersion("3.2.0-rc.2", null));
  }

  @Test
  public void nullVersion() {
    assertNull(ApplicationVersionUtils.toDisplayVersion(null, "prod"));
  }

  @Test
  public void productionOffersTheFullVersionAsAHint() {
    assertEquals("3.2.0-rc.2", ApplicationVersionUtils.toFullVersionHint("3.2.0-rc.2", "prod"));
    assertEquals("3.2.0-rc.2", ApplicationVersionUtils.toFullVersionHint("3.2.0-rc.2", "PROD"));
  }

  @Test
  public void noHintWhenTheFullVersionIsAlreadyShown() {
    assertNull(ApplicationVersionUtils.toFullVersionHint("3.2.0-rc.2", "dev"));
    assertNull(ApplicationVersionUtils.toFullVersionHint("3.2.0-rc.2", "test"));
    assertNull(ApplicationVersionUtils.toFullVersionHint("3.2.0-rc.2", null));
    assertNull(ApplicationVersionUtils.toFullVersionHint("3.2.0", "prod"));
    assertNull(ApplicationVersionUtils.toFullVersionHint(null, "prod"));
  }

}

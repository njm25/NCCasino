package org.nc.nccasino.helpers;

import org.bukkit.entity.CopperGolem;
import org.bukkit.entity.CopperGolem.CopperWeatherState;
import org.bukkit.entity.Zombie;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CopperGolemStateTest {
    @Test
    void readsSpigotsWeatherState() {
        CopperGolem golem = mock(CopperGolem.class);
        when(golem.getWeatherState()).thenReturn(CopperWeatherState.WEATHERED);
        assertEquals(CopperWeatherState.WEATHERED, CopperGolemState.get(golem));
    }

    @Test
    void cyclesToTheNextStageAndWrapsAfterOxidized() {
        CopperGolem golem = mock(CopperGolem.class);
        when(golem.getWeatherState()).thenReturn(CopperWeatherState.EXPOSED);
        assertEquals(CopperWeatherState.WEATHERED, CopperGolemState.cycle(golem));
        verify(golem).setWeatherState(CopperWeatherState.WEATHERED);

        when(golem.getWeatherState()).thenReturn(CopperWeatherState.OXIDIZED);
        assertEquals(CopperWeatherState.UNAFFECTED, CopperGolemState.cycle(golem));
        verify(golem).setWeatherState(CopperWeatherState.UNAFFECTED);
    }

    @Test
    void anotherMobIsNotAGolemAndHasNoState() {
        Zombie zombie = mock(Zombie.class);
        assertFalse(CopperGolemState.is(zombie));
        assertNull(CopperGolemState.get(zombie));
        assertNull(CopperGolemState.cycle(zombie));
        assertTrue(CopperGolemState.is(mock(CopperGolem.class)));
    }

    @Test
    void noStateMeansNullNotACrash() {
        CopperGolem golem = mock(CopperGolem.class);
        assertNull(CopperGolemState.get(golem));
        assertNull(CopperGolemState.cycle(golem));
        assertEquals("unknown", VariantNames.id(CopperGolemState.get(golem)));
    }

    @Test
    void aWaxedGolemStopsWeathering() {
        CopperGolem golem = mock(CopperGolem.class);
        CopperGolemState.wax(golem);
        verify(golem).setNextWeatheringTick(-2L);

        Zombie zombie = mock(Zombie.class);
        CopperGolemState.wax(zombie);
        verifyNoInteractions(zombie);
    }
}

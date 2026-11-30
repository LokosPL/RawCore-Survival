package pl.lokos.core.cosmetics;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class BodyYawTest {
    @Test void headWithin50DoesNotMoveBody(){
        float body=0;
        for(int i=0;i<20;i++)body=BodyYaw.step(body,40f,false,0f);
        assertEquals(0f,body,0.01f);
    }
    @Test void headBetween50And75NudgesBodyGradually(){
        float body=0;
        for(int i=0;i<40;i++)body=BodyYaw.step(body,60f,false,0f);
        assertTrue(body>=11.9f&&body<=60f,String.valueOf(body)); // jak w grze: ciało dogania głowę, gdy różnica >50°
    }
    @Test void headBeyond75DragsBody(){
        float body=BodyYaw.step(0f,120f,false,0f);
        assertTrue(Math.abs(BodyYaw.wrap(120f-body))<=75f+0.01f);
        assertTrue(body>40f);
    }
    @Test void walkingTurnsBodyTowardMovement(){
        float body=0;
        for(int i=0;i<30;i++)body=BodyYaw.step(body,0f,true,0f);
        assertEquals(0f,body,0.5f);
        float forward=BodyYaw.moveYaw(0,1); // ruch w +z = yaw 0
        assertEquals(0f,forward,0.01f);
    }
    @Test void wrapStaysInRange(){
        assertEquals(-170f,BodyYaw.wrap(190f),0.01f);
        assertEquals(170f,BodyYaw.wrap(-190f),0.01f);
    }
}

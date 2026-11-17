package dev.physicalist;

import java.util.*;
import com.mojang.authlib.GameProfile;
import net.minecraft.nbt.*;
import net.minecraft.network.syncher.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.*;
import org.joml.Quaternionf;

/** Nonliving test dummy of a player or any mob: six independently rotating boxes joined by elastic sockets. */
public final class PlayerRagdollEntity extends Entity implements PhysicalistBodyProvider,PhysicalistDragTarget {
 private static final EntityDataAccessor<CompoundTag> MOB=SynchedEntityData.defineId(PlayerRagdollEntity.class,EntityDataSerializers.COMPOUND_TAG);
 private static final EntityDataAccessor<CompoundTag> POSE=SynchedEntityData.defineId(PlayerRagdollEntity.class,EntityDataSerializers.COMPOUND_TAG);
 /**
  * Rest layout facing +z with the feet at y=0: 0 head, 1 torso, 2/3 arms or front legs (-x/+x), 4/5 legs or hind
  * legs. Every limb hangs off the torso; twist turns a limb about its own (local y) axis, swing is the cone.
  * Upright rigs also have anatomical ranges ({@link #range}), which replace the symmetric cone.
  */
 public record Rig(Vec3[] half,Vec3[] center,double[] mass,Vec3[] torsoAnchor,Vec3[] limbAnchor,double[] twist,double[] swing,boolean upright,boolean fitted,boolean folded){
  private static Vec3 v(double x,double y,double z){return new Vec3(x,y,z);}
  /**
   * Anatomical joint range of a part relative to the torso, in radians, or null for the symmetric cone: {twist min,
   * twist max (about the limb's own y), flex min, flex max (about the torso's x: negative swings an arm or leg
   * forward, positive tips the head forward), side min, side max (about the torso's z: positive swings toward +x)}.
   * Shoulders lift the arm forward and up over the head but back only about 50 degrees, and out sideways but barely
   * across the chest; hips raise the leg forward to about 115 degrees, back about 25, out 45 and in 17; the neck nods
   * and turns but cannot spin round.
   */
  public double[] range(int part){
   if(!upright||part==1)return null;
   if(part==0)return new double[]{-1.2,1.2,-.8,1.0,-.6,.6};
   if(folded&&part<4)return FOLDED;
   double side=Math.signum(torsoAnchor[part].x);boolean arm=part<4;
   double out=arm?2.9:.8,in=arm?.3:.3;double lo=side>0?-in:-out,hi=side>0?out:in;
   return arm?new double[]{-1.0,1.0,-3.0,.9,lo,hi}:new double[]{-.5,.5,-2.0,.45,lo,hi};
  }
  /** A broken bone: the limb flops about loosely, held on only by the flesh. */
  public static final double[] BROKEN={-2.6,2.6,-3.0,3.0,-3.0,3.0};
  private static final double[] TWIST={.9,0,.9,.9,.5,.5},SWING={1.13,0,2.53,2.53,1.4,1.4};
  /**
   * An upright body as its entity model lays it out, in model pixels (y down, feet at y=24, the +x arm and leg only):
   * boxes {min x,y,z, max x,y,z} and the model's own pivots of the neck, shoulder and hip, where the joints go.
   */
  record Shape(double[] head,double[] neck,double[] body,double[] arm,double[] shoulder,double[] leg,double[] hip,boolean folded){
   Shape(double[] head,double[] neck,double[] body,double[] arm,double[] shoulder,double[] leg,double[] hip){this(head,neck,body,arm,shoulder,leg,hip,false);}
  }
  static final Shape HUMANOID=new Shape(new double[]{-4,-8,-4,4,0,4},new double[]{0,0,0},new double[]{-4,0,-2,4,12,2},new double[]{4,0,-2,8,12,2},new double[]{5,2,0},new double[]{-.1,12,-2,3.9,24,2},new double[]{1.9,12,0});
  static final Shape PIGLIN=new Shape(new double[]{-5,-8,-4,5,0,4},HUMANOID.neck,HUMANOID.body,HUMANOID.arm,HUMANOID.shoulder,HUMANOID.leg,HUMANOID.hip);
  static final Shape SKELETON=new Shape(HUMANOID.head,HUMANOID.neck,HUMANOID.body,new double[]{4,0,-1,6,12,1},new double[]{5,2,0},new double[]{1,12,-1,3,24,1},new double[]{2,12,0});
  /**
   * Villagers, witches, traders: a tall head, a deep body, and the arms folded across the chest as the model holds them.
   * The folded arms stay one block in front of the chest: each half is a box held fast at the chest.
   */
  static final Shape VILLAGER=new Shape(new double[]{-4,-10,-4,4,0,4},new double[]{0,0,0},new double[]{-4,0,-3,4,12,3},new double[]{.15,.2,-6.55,8,8.75,-3.3},new double[]{4,1,-3},new double[]{0,12,-2,4,24,2},new double[]{2,12,0},true);
  /** Illagers and zombie villagers: a villager with separate arms. */
  static final Shape ILLAGER=new Shape(VILLAGER.head,VILLAGER.neck,VILLAGER.body,HUMANOID.arm,HUMANOID.shoulder,VILLAGER.leg,VILLAGER.hip);
  /** Folded arms barely move against the chest. */
  static final double[] FOLDED={-.05,.05,-.05,.05,-.05,.05};
  static final Shape IRON_GOLEM=new Shape(new double[]{-4,-19,-7.5,4,-9,.5},new double[]{0,-9,-2},new double[]{-9,-9,-6,9,8,5},new double[]{9,-9.5,-3,13,20.5,3},new double[]{10,-7,0},new double[]{1.5,8,-3,7.5,24,2},new double[]{5,11,0});
  static final Shape ENDERMAN=new Shape(new double[]{-4,-21,-4,4,-13,4},new double[]{0,-13,0},new double[]{-4,-14,-2,4,-2,2},new double[]{4,-14,-1,6,16,1},new double[]{5,-12,0},new double[]{1,-5,-1,3,25,1},new double[]{2,-5,0});
  private record Kind(Shape shape,double height){}
  /** Vanilla upright mobs: their model's shape and the height of an adult (babies and big variants scale from it). */
  private static final Map<String,Kind> KINDS=new HashMap<>();
  static{
   // Giants and wither skeletons are the same models drawn bigger (by 6 and 1.2): their height over that factor.
   for(String id:List.of("zombie","husk","drowned"))KINDS.put("minecraft:"+id,new Kind(HUMANOID,1.95));KINDS.put("minecraft:giant",new Kind(HUMANOID,2));
   for(String id:List.of("piglin","piglin_brute","zombified_piglin"))KINDS.put("minecraft:"+id,new Kind(PIGLIN,1.95));
   for(String id:List.of("skeleton","stray","bogged"))KINDS.put("minecraft:"+id,new Kind(SKELETON,1.99));KINDS.put("minecraft:wither_skeleton",new Kind(SKELETON,2));
   for(String id:List.of("villager","witch","wandering_trader"))KINDS.put("minecraft:"+id,new Kind(VILLAGER,1.95));
   for(String id:List.of("pillager","vindicator","evoker","illusioner","zombie_villager"))KINDS.put("minecraft:"+id,new Kind(ILLAGER,1.95));
   KINDS.put("minecraft:iron_golem",new Kind(IRON_GOLEM,2.7));KINDS.put("minecraft:enderman",new Kind(ENDERMAN,2.9));
  }
  private static Vec3 model(double x,double y,double z,double s){return new Vec3(x/16*s,(24-y)/16*s,-z/16*s);}
  private static Vec3 centre(double[] b,double s){return model((b[0]+b[3])/2,(b[1]+b[4])/2,(b[2]+b[5])/2,s);}
  private static Vec3 halfOf(double[] b,double s){return v(Math.abs(b[3]-b[0])/32*s,Math.abs(b[4]-b[1])/32*s,Math.abs(b[5]-b[2])/32*s);}
  private static Vec3 mirror(Vec3 p){return v(-p.x,p.y,p.z);}
  /**
   * The rig of an upright model at scale s: every box where the model draws it and every joint at the model's own
   * pivot, so a limb turns where the model's limb turns. Arms stand just clear of the body, legs just clear of each
   * other and of the body above them, or the boxes would hold each other up at rest; the head sits just above the neck.
   */
  static Rig shaped(Shape m,double s,double mass){
   Vec3 torso=centre(m.body,s),torsoHalf=halfOf(m.body,s);
   Vec3 head=centre(m.head,s).add(0,.03*s,0),headHalf=halfOf(m.head,s);
   Vec3 arm=centre(m.arm,s),armHalf=halfOf(m.arm,s);double clear=torsoHalf.x+.025*s-(arm.x-armHalf.x);if(clear>0&&!m.folded)arm=arm.add(clear,0,0);
   Vec3 leg=centre(m.leg,s),legHalf=halfOf(m.leg,s);double apart=.015*s-(leg.x-legHalf.x);if(apart>0)leg=leg.add(apart,0,0);
   double top=Math.min(leg.y+legHalf.y,torso.y-torsoHalf.y-.03*s),bottom=leg.y-legHalf.y;if(top-bottom<legHalf.y)top=bottom+legHalf.y;leg=v(leg.x,(top+bottom)/2,leg.z);legHalf=v(legHalf.x,(top-bottom)/2,legHalf.z);
   Vec3 neck=model(m.neck[0],m.neck[1],m.neck[2],s),shoulder=model(m.shoulder[0],m.shoulder[1],m.shoulder[2],s),hip=model(m.hip[0],m.hip[1],m.hip[2],s);
   shoulder=v(shoulder.x,Math.min(shoulder.y,arm.y+armHalf.y),shoulder.z);hip=v(hip.x,Math.min(hip.y,top),hip.z);
   Vec3[] half={headHalf,torsoHalf,armHalf,armHalf,legHalf,legHalf},center={head,torso,mirror(arm),arm,mirror(leg),leg};
   Vec3[] joint={neck,Vec3.ZERO,mirror(shoulder),shoulder,mirror(hip),hip},torsoAnchor=new Vec3[6],limbAnchor=new Vec3[6];
   for(int i=0;i<6;i++){torsoAnchor[i]=i==1?Vec3.ZERO:joint[i].subtract(torso);limbAnchor[i]=i==1?Vec3.ZERO:joint[i].subtract(center[i]);}
   double[] masses={1.5,4,1,1,1,1};for(int i=0;i<6;i++)masses[i]*=mass;
   return new Rig(half,center,masses,torsoAnchor,limbAnchor,TWIST,SWING,true,true,m.folded);
  }
  public static final Rig PLAYER=shaped(HUMANOID,1,1);
  /** Upright mobs (zombies, villagers, golems): the player layout stretched to the mob's box. */
  static Rig humanoid(double width,double height){
   double sx=width/.6,sy=height/1.8,mass=Math.clamp(sx*sx*sy,.15,12);Vec3 scale=v(sx,sy,sx);
   Vec3[][] parts={PLAYER.half,PLAYER.center,PLAYER.torsoAnchor,PLAYER.limbAnchor};Vec3[][] out=new Vec3[4][6];
   for(int k=0;k<4;k++)for(int i=0;i<6;i++)out[k][i]=parts[k][i].multiply(scale);
   double[] masses=PLAYER.mass.clone();for(int i=0;i<6;i++)masses[i]*=mass;return new Rig(out[0],out[1],masses,out[2],out[3],PLAYER.twist,PLAYER.swing,true,false,false);
  }
  static final double[] QUAD_TWIST={.6,0,.3,.3,.3,.3},QUAD_SWING={.8,0,1.1,1.1,1.1,1.1};
  private record Beast(double height,double scale,double[] shape){}
  /**
   * Vanilla animals measured from their models (the rest frame at render scale 1, feet at y=0, facing +z): head box,
   * neck joint, body box, then for the -x and +x front legs and the -x and +x hind legs a box and its hip joint. Boxes
   * are {min x,y,z, max x,y,z}. Joints are the model's own pivots, or the top of the leg where the model hangs a leg off
   * a pivot beside it. Height is the adult's box, scale what its renderer draws it at.
   */
  private static final Map<String,Beast> BEASTS=new HashMap<>();
  private static void animal(String id,double height,double scale,double[] shape){BEASTS.put("minecraft:"+id,new Beast(height,scale,shape));}
  static{
   animal("cow",1.4,1,new double[]{-0.3125,1.001,0.5,0.3125,1.5635,0.875,0,1.251,0.5,-0.375,0.6885,-0.625,0.375,1.376,0.5,-0.375,0.001,0.25,-0.125,0.751,0.5,-0.25,0.751,0.375,0.125,0.001,0.25,0.375,0.751,0.5,0.25,0.751,0.375,-0.375,0.001,-0.5625,-0.125,0.751,-0.3125,-0.25,0.751,-0.4375,0.125,0.001,-0.5625,0.375,0.751,-0.3125,0.25,0.751,-0.4375});
   BEASTS.put("minecraft:mooshroom",BEASTS.get("minecraft:cow"));
   animal("pig",0.9,1,new double[]{-0.25,0.501,0.375,0.25,1.001,0.9375,0,0.751,0.375,-0.3125,0.376,-0.5,0.3125,0.876,0.5,-0.3125,0.001,0.1875,-0.0625,0.376,0.4375,-0.1875,0.376,0.3125,0.0625,0.001,0.1875,0.3125,0.376,0.4375,0.1875,0.376,0.3125,-0.3125,0.001,-0.5625,-0.0625,0.376,-0.3125,-0.1875,0.376,-0.4375,0.0625,0.001,-0.5625,0.3125,0.376,-0.3125,0.1875,0.376,-0.4375});
   animal("sheep",1.3,1,new double[]{-0.1875,1.001,0.375,0.1875,1.376,0.875,0,1.126,0.5,-0.25,0.751,-0.5,0.25,1.126,0.5,-0.3125,0.001,0.1875,-0.0625,0.751,0.4375,-0.1875,0.751,0.3125,0.0625,0.001,0.1875,0.3125,0.751,0.4375,0.1875,0.751,0.3125,-0.3125,0.001,-0.5625,-0.0625,0.751,-0.3125,-0.1875,0.751,-0.4375,0.0625,0.001,-0.5625,0.3125,0.751,-0.3125,0.1875,0.751,-0.4375});
   animal("polar_bear",1.4,1.2,new double[]{-0.2813,0.626,0.75,0.2813,1.126,1.375,0,0.876,1,-0.4375,0.501,-0.8125,0.4375,1.1885,0.8125,-0.3438,0.001,0.25,-0.0938,0.626,0.625,-0.2188,0.626,0.5,0.0938,0.001,0.25,0.3438,0.626,0.625,0.2188,0.626,0.5,-0.4063,0.001,-0.75,-0.1563,0.626,-0.25,-0.2813,0.626,-0.375,0.1563,0.001,-0.75,0.4063,0.626,-0.25,0.2813,0.626,-0.375});
   animal("panda",1.25,1,new double[]{-0.5313,0.4697,0.75,0.5313,1.2823,1.4375,0,0.7822,1.0625,-0.5937,0.4697,-0.8125,0.5937,1.2822,0.8125,-0.5313,0.001,0.375,-0.1563,0.5635,0.75,-0.3438,0.5635,0.5625,0.1563,0.001,0.375,0.5313,0.5635,0.75,0.3438,0.5635,0.5625,-0.5313,0.001,-0.75,-0.1563,0.5635,-0.375,-0.3438,0.5635,-0.5625,0.1563,0.001,-0.75,0.5313,0.5635,-0.375,0.3438,0.5635,-0.5625});
   animal("goat",1.3,1,new double[]{-0.3125,0.376,0.2747,0.375,1.626,0.9916,0.0625,0.626,0.2747,-0.3125,0.251,-0.5625,0.375,1.126,0.5,-0.1875,0.001,0.1875,0,0.626,0.375,-0.1875,0.626,0.375,0.0625,0.001,0.1875,0.25,0.626,0.375,0.0625,0.626,0.375,-0.1875,0.001,-0.4375,0,0.376,-0.25,-0.0938,0.376,-0.3438,0.0625,0.001,-0.4375,0.25,0.376,-0.25,0.1563,0.376,-0.3438});
   double[] horse={-0.1937,0.8637,0.2143,0.1937,2.1109,1.4726,0,1.251,0.75,-0.3125,0.6885,-0.625,0.3125,1.3135,0.75,-0.3125,0.0016,0.6187,-0.0625,0.6891,0.8687,-0.25,0.626,0.75,0.0625,0.0016,0.6187,0.3125,0.6891,0.8687,0.25,0.626,0.75,-0.3125,0.0016,-0.625,-0.0625,0.6891,-0.375,-0.25,0.626,-0.4375,0.0625,0.0016,-0.625,0.3125,0.6891,-0.375,0.25,0.626,-0.4375};
   for(String id:List.of("horse","skeleton_horse","zombie_horse"))animal(id,1.6,1.1,horse);
   double[] donkey=horse.clone();donkey[0]=-0.2521;donkey[3]=0.2521;donkey[4]=2.2719;animal("donkey",1.5,.87,donkey);animal("mule",1.6,.92,donkey);
   double[] llama={-0.25,0.9385,0.375,0.25,2.251,1,0,1.0635,0.375,-0.375,0.751,-0.625,0.375,1.376,0.5,-0.3438,0.001,0.1875,-0.0938,0.876,0.4375,-0.2188,0.876,0.3125,0.0938,0.001,0.1875,0.3438,0.876,0.4375,0.2188,0.876,0.3125,-0.3438,0.001,-0.5,-0.0938,0.876,-0.25,-0.2188,0.876,-0.375,0.0938,0.001,-0.5,0.3438,0.876,-0.25,0.2188,0.876,-0.375};
   animal("llama",1.87,1,llama);animal("trader_llama",1.87,1,llama);
   animal("wolf",0.85,1,new double[]{-0.1875,0.4697,0.3125,0.1875,0.9697,0.75,-0.0625,0.6572,0.4375,-0.25,0.4385,-0.5625,0.25,0.876,0.375,-0.1563,0.001,0.1875,-0.0313,0.501,0.3125,-0.1563,0.501,0.25,0.0313,0.001,0.1875,0.1563,0.501,0.3125,0.0313,0.501,0.25,-0.1563,0.001,-0.5,-0.0313,0.501,-0.375,-0.1563,0.501,-0.4375,0.0313,0.001,-0.5,0.1563,0.501,-0.375,0.0313,0.501,-0.4375});
   animal("fox",0.7,1,new double[]{-0.25,0.2191,0.125,0.25,0.7197,0.6875,-0.0625,0.4697,0.1875,-0.1875,0.2822,-0.5624,0.1875,0.6572,0.1251,-0.1875,0.001,-0.0625,-0.0625,0.376,0.0625,-0.125,0.376,0,0.0625,0.001,-0.0625,0.1875,0.376,0.0625,0.125,0.376,0,-0.1875,0.001,-0.5,-0.0625,0.376,-0.375,-0.125,0.376,-0.4375,0.0625,0.001,-0.5,0.1875,0.376,-0.375,0.125,0.376,-0.4375});
   double[] cat={-0.1563,0.4385,0.4375,0.1563,0.751,0.8125,0,0.5635,0.5625,-0.125,0.251,-0.5625,0.125,0.626,0.4375,-0.1375,-0.0053,0.1875,-0.0125,0.6197,0.3125,-0.075,0.6197,0.3125,0.0125,-0.0053,0.1875,0.1375,0.6197,0.3125,0.075,0.6197,0.3125,-0.1312,0.001,-0.5,-0.0063,0.376,-0.375,-0.0688,0.376,-0.375,0.0063,0.001,-0.5,0.1312,0.376,-0.375,0.0688,0.376,-0.375};
   animal("ocelot",0.7,1,cat);animal("cat",0.7,.8,cat);
   animal("chicken",0.7,1,new double[]{-0.125,0.5635,0.1875,0.125,0.9385,0.375,0,0.5635,0.25,-0.1875,0.3135,-0.25,0.1875,0.6885,0.25,-0.25,0.4385,-0.1875,-0.1875,0.6885,0.1875,-0.25,0.6885,0,0.1875,0.4385,-0.1875,0.25,0.6885,0.1875,0.25,0.6885,0,-0.1875,0.001,-0.0625,0,0.3135,0.125,-0.125,0.3135,-0.0625,0,0.001,-0.0625,0.1875,0.3135,0.125,0.0625,0.3135,-0.0625});
   animal("rabbit",0.5,1,new double[]{-0.1563,0.501,0.0625,0.1563,0.751,0.375,0,0.501,0.0625,-0.1875,0.1373,-0.5428,0.1875,0.6447,0.1514,-0.25,-0.0032,0.0009,-0.125,0.4494,0.2,-0.1875,0.4385,0.0625,0.125,-0.0032,0.0009,0.25,0.4494,0.2,0.1875,0.4385,0.0625,-0.25,0.001,-0.5249,-0.125,0.4072,0,-0.1875,0.4072,-0.2313,0.125,0.001,-0.5249,0.25,0.4072,0,0.1875,0.4072,-0.2313});
   double[] hoglin={-0.7024,0.3458,0.6064,0.7024,1.4965,1.7032,0,1.376,0.75,-0.5,0.626,-0.8125,0.5,1.501,0.8125,-0.4375,0.001,0.3438,-0.0625,0.876,0.7188,-0.25,0.876,0.5313,0.0625,0.001,0.3438,0.4375,0.876,0.7188,0.25,0.876,0.5313,-0.4688,0.001,-0.7813,-0.1563,0.6885,-0.4688,-0.3125,0.6885,-0.625,0.1563,0.001,-0.7813,0.4688,0.6885,-0.4688,0.3125,0.6885,-0.625};
   animal("hoglin",1.4,1,hoglin);animal("zoglin",1.4,1,hoglin);
   animal("ravager",2.2,1,new double[]{-0.625,0.8135,-0.3438,0.625,2.3221,2.0551,0,1.9385,-0.3438,-0.4375,1.001,-1.3125,0.4375,2.251,0.5,-0.75,0.001,0.0625,-0.25,2.3135,0.5625,-0.5,2.3135,0.3125,0.25,0.001,0.0625,0.75,2.3135,0.5625,0.5,2.3135,0.3125,-0.75,0.001,-1.375,-0.25,2.3135,-0.875,-0.5,2.3135,-1.125,0.25,0.001,-1.375,0.75,2.3135,-0.875,0.5,2.3135,-1.125});
   animal("camel",2.375,1,new double[]{-0.3125,1.376,0.375,0.3125,2.751,1.9375,0,1.4385,0.625,-0.4688,1.251,-0.8125,0.4688,2.001,0.875,-0.4625,0.001,0.5,-0.15,1.3135,0.8125,-0.3063,1.3135,0.6563,0.15,0.001,0.5,0.4625,1.3135,0.8125,0.3063,1.3135,0.6563,-0.4625,0.001,-0.75,-0.15,1.3135,-0.4375,-0.3063,1.3135,-0.5938,0.15,0.001,-0.75,0.4625,1.3135,-0.4375,0.3063,1.3135,-0.5938});
   animal("turtle",0.4,1,new double[]{-0.1875,0.0635,0.4375,0.1875,0.376,0.8125,0,0.3135,0.625,-0.5937,0.001,-0.8125,0.5937,0.5635,0.4375,-1.125,0.126,0.0625,-0.3125,0.1885,0.375,-0.3125,0.1885,0.25,0.3125,0.126,0.0625,1.125,0.1885,0.375,0.3125,0.1885,0.25,-0.3438,0.0635,-1.3125,-0.0938,0.126,-0.6875,-0.2188,0.126,-0.6875,0.0938,0.0635,-1.3125,0.3438,0.126,-0.6875,0.2188,0.126,-0.6875});
   animal("armadillo",0.65,1,new double[]{-0.2092,0.0586,0.3558,0.2092,0.5607,0.5909,0,0.3135,0.4375,-0.25,0.126,-0.375,0.25,0.626,0.375,-0.1875,0.001,0.1875,-0.0625,0.1885,0.3125,-0.125,0.1885,0.25,0.0625,0.001,0.1875,0.1875,0.1885,0.3125,0.125,0.1885,0.25,-0.1875,0.001,-0.3125,-0.0625,0.1885,-0.1875,-0.125,0.1885,-0.25,0.0625,0.001,-0.3125,0.1875,0.1885,-0.1875,0.125,0.1885,-0.25});
   animal("creeper",1.7,1,new double[]{-0.25,1.126,-0.25,0.25,1.626,0.25,0,1.126,0,-0.25,0.376,-0.125,0.25,1.126,0.125,-0.25,0.001,0.125,0,0.376,0.375,-0.125,0.376,0.25,0,0.001,0.125,0.25,0.376,0.375,0.125,0.376,0.25,-0.25,0.001,-0.375,0,0.376,-0.125,-0.125,0.376,-0.25,0,0.001,-0.375,0.25,0.376,-0.125,0.125,0.376,-0.25});
  }
  private static boolean overlap(double[] a,double[] b){return a[0]<b[3]&&a[3]>b[0]&&a[1]<b[4]&&a[4]>b[1]&&a[2]<b[5]&&a[5]>b[2];}
  /**
   * An animal's rig from its measured model at scale s. Where the model sinks the head or a leg into the body (as most
   * do, to hide the seam), the box is cut back to just clear of it, so the boxes do not hold each other at rest; the
   * joints stay at the model's pivots. Legs side by side are kept just apart.
   */
  static Rig animal(double[] d,double s,double mass){
   double[] head=Arrays.copyOfRange(d,0,6),body=Arrays.copyOfRange(d,9,15);double[][] leg=new double[4][],hip=new double[4][];
   for(int k=0;k<4;k++){leg[k]=Arrays.copyOfRange(d,15+k*9,21+k*9);hip[k]=Arrays.copyOfRange(d,21+k*9,24+k*9);}
   // The head and legs keep the model's full boxes even where they sink into the body: an animal's limbs do not touch
   // its own body (see collidesWithTorso), so a leg turns about its real hip instead of a stump hanging under it. A
   // head that reaches down in front of the front legs (a ravager's) is cut back to in front of them.
   for(int k=0;k<2;k++){var l=leg[k];if(!overlap(head,l))continue;double front=l[5]+.02-head[2];if(front>0&&front<(head[5]-head[2])*.6)head[2]+=front;}
   for(int k=0;k<4;k+=2){double gap=leg[k+1][0]-leg[k][3];if(gap<.015){double out=(.015-gap)/2;leg[k][0]-=out;leg[k][3]-=out;leg[k+1][0]+=out;leg[k+1][3]+=out;}}
   double[][] box={head,body,leg[0],leg[1],leg[2],leg[3]};double[][] joint={Arrays.copyOfRange(d,6,9),null,hip[0],hip[1],hip[2],hip[3]};
   Vec3[] half=new Vec3[6],center=new Vec3[6],torsoAnchor=new Vec3[6],limbAnchor=new Vec3[6];
   for(int i=0;i<6;i++){var b=box[i];center[i]=v((b[0]+b[3])/2*s,(b[1]+b[4])/2*s,(b[2]+b[5])/2*s);half[i]=v((b[3]-b[0])/2*s,(b[4]-b[1])/2*s,(b[5]-b[2])/2*s);}
   for(int i=0;i<6;i++){if(i==1){torsoAnchor[i]=limbAnchor[i]=Vec3.ZERO;continue;}Vec3 j=v(joint[i][0]*s,joint[i][1]*s,joint[i][2]*s);torsoAnchor[i]=j.subtract(center[1]);limbAnchor[i]=j.subtract(center[i]);}
   return new Rig(half,center,new double[]{mass*.12,mass*.6,mass*.07,mass*.07,mass*.07,mass*.07},torsoAnchor,limbAnchor,QUAD_TWIST,QUAD_SWING,false,true,false);
  }
  /** Whether the head and limbs collide with the torso: not for animals, whose models sink them deep into the body. */
  public boolean collidesWithTorso(){return upright||!fitted;}
  /** The mobs with a rig measured from their model. */
  static Set<String> measured(){var all=new TreeSet<>(BEASTS.keySet());all.addAll(KINDS.keySet());return all;}
  /** A known mob is built from its model's shape; anything else from its size. */
  static Rig of(String type,double width,double height,boolean blob){
   var beast=type==null||blob?null:BEASTS.get(type);
   if(beast!=null)return animal(beast.shape,Math.clamp(height/beast.height*beast.scale,.05,8),Math.clamp(width*width*height/(.6*.6*1.8),.1,25));
   var kind=type==null?null:KINDS.get(type);if(kind==null||blob)return of(width,height,blob);
   double s=Math.clamp(height/kind.height,.1,8);return shaped(kind.shape,s,Math.clamp((width/.6)*(width/.6)*(height/1.8),.15,40));
  }
  /** Animals: a horizontal torso on four legs with the head in front. */
  static Rig quadruped(double width,double height){return quadruped(width,height,false);}
  /** A blob (slimes, magma cubes) has no legs to stand on: stubs under a body as big as the mob. */
  static Rig quadruped(double width,double height,boolean blob){
   double legs=blob?Math.max(.03,height*.04):Math.clamp(height*.45,.12,2),body=blob?height-legs:Math.max(.15,(height-legs)*.85),length=width*1.1,side=width*.36,leg=Math.clamp(width*.12,.04,.35),head=Math.clamp(width*.28,.08,.5);
   double mass=Math.clamp(width*width*height/(.6*.6*1.8),.1,25);Vec3 torso=v(0,legs+body/2,0);
   Vec3[] half=new Vec3[6],center=new Vec3[6],torsoAnchor=new Vec3[6],limbAnchor=new Vec3[6];
   half[1]=v(side,body/2,length/2);center[1]=torso;torsoAnchor[1]=limbAnchor[1]=Vec3.ZERO;
   half[0]=v(head,head,head);torsoAnchor[0]=v(0,body*.3,length/2);limbAnchor[0]=v(0,-head*.3,-head);center[0]=torso.add(torsoAnchor[0]).subtract(limbAnchor[0]).add(0,0,.02);
   for(int i=2;i<6;i++){double x=(i%2==0?-1:1)*(side-leg),z=(i<4?1:-1)*(length/2-leg*1.5);// A gap below the torso, as at the player's hips: a leg flush with it hit the torso as soon as it tilted and held the animal up.
    double gap=Math.min(.05,legs*.15);half[i]=v(leg,(legs-gap)/2,leg);center[i]=v(x,(legs-gap)/2,z);torsoAnchor[i]=v(x,-body/2,z);limbAnchor[i]=v(0,(legs-gap)/2+gap,0);}
   return new Rig(half,center,new double[]{mass*.12,mass*.6,mass*.07,mass*.07,mass*.07,mass*.07},torsoAnchor,limbAnchor,QUAD_TWIST,QUAD_SWING,false,false,false);
  }
  static Rig of(double width,double height){return of(width,height,false);}
  static Rig of(double width,double height,boolean blob){return blob?quadruped(width,height,true):height>=width*1.6?humanoid(width,height):quadruped(width,height);}
 }
 private static final double[] COMPLIANCE={.00005,0,.00008,.00008,.00003,.00003},DAMPING={.25,0,.22,.22,.28,.28};
 private final List<RigidBodyState> parts=new ArrayList<>();private final List<ElasticJoint> joints=new ArrayList<>();
 private Vec3[] previous=new Vec3[6],target=new Vec3[6];private Quaternionf[] previousQ=new Quaternionf[6],targetQ=new Quaternionf[6];
 private GameProfile owner=new GameProfile(new UUID(0,0),"Ragdoll");private boolean ready,sleeping;private int quiet,age,lerp;private boolean pausedForChunks;
 private Rig rig=Rig.PLAYER;private CompoundTag mob=new CompoundTag();
 public PlayerRagdollEntity(EntityType<? extends PlayerRagdollEntity> type,Level level){super(type,level);noPhysics=true;noCulling=true;setNoGravity(true);}
 @Override protected void defineSynchedData(SynchedEntityData.Builder b){b.define(MOB,new CompoundTag());b.define(POSE,new CompoundTag());}
 public List<RigidBodyState> limbs(){ensure();return Collections.unmodifiableList(parts);}
 public GameProfile owner(){return owner;}
 public Rig rig(){return rig;}
 /** Entity type this is a ragdoll of, or null for a player ragdoll. */
 public EntityType<?> mobType(){var key=net.minecraft.resources.ResourceLocation.tryParse(mob.getString("Type"));return key==null||!net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.containsKey(key)?null:net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.get(key);}
 /** Saved data of the original mob (variant, colour, profession), for rendering it. */
 public CompoundTag mobData(){return mob.getCompound("Data");}
 public boolean sleeping(){return sleeping;}
 public boolean pausedForChunks(){return pausedForChunks;}
 /** Ragdoll of a player at a point (torso centre), facing where the player faces. */
 public void initialize(Player player,Vec3 at){owner=player.getGameProfile();setPos(at);ensure();place(player.yBodyRot,false,player.getDeltaMovement(),Double.NaN);publish();}
 /** Limp ragdoll copy of any entity, standing where it stands and facing where it faces; it starts tipping over. */
 public void initialize(Entity source){
  if(source instanceof Player player){owner=player.getGameProfile();setPos(source.position().add(0,rig.center[1].y,0));ensure();}
  else{
   var tag=new CompoundTag();tag.putString("Type",EntityType.getKey(source.getType()).toString());tag.putDouble("W",source.getBbWidth());tag.putDouble("H",source.getBbHeight());if(source instanceof net.minecraft.world.entity.monster.Slime)tag.putBoolean("Blob",true);
   var data=source.saveWithoutId(new CompoundTag());for(String key:List.of("Pos","Motion","Rotation","UUID","Passengers","Brain","Inventory","Items","ArmorItems","HandItems","Attributes","ActiveEffects","Leash","Offers","Gossips","HurtTime","DeathTime","Health","CustomName"))data.remove(key);
   if(data.sizeInBytes()<8192)tag.put("Data",data);setMob(tag);
   setPos(source.position().add(0,rig.center[1].y,0));ensure();
  }
  place(source instanceof LivingEntity living?living.yBodyRot:source.getYRot(),true,source.getDeltaMovement(),source.getY());
  publish();
 }
 /**
  * Turns the rest pose to a facing and sets it on the ground (groundY, NaN keeps the height). A ragdoll built in its
  * exact rest pose balances like a statue: two legs only until a wobble puts it to sleep, four flat feet for good. A
  * limp one starts tipping over sideways (about its facing axis); an animal already lies half on its side.
  */
 /** Development photos (-Dphysicalist.photo.stand): ragdolls start upright in their rest pose. */
 private static final boolean STAND=Boolean.getBoolean("physicalist.photo.stand");
 private void place(float yaw,boolean tip,Vec3 velocity,double groundY){
  tip&=!STAND;var random=level().getRandom();float side=random.nextBoolean()?1:-1;
  var turn=new Quaternionf().rotationY((float)Math.toRadians(-yaw));if(tip&&!rig.upright())turn.rotateZ(side*1.2F);
  var f=turn.transform(new org.joml.Vector3f(0,0,1));Vec3 roll=tip?new Vec3(f.x,f.y,f.z).scale(side*.07):Vec3.ZERO,c=parts.get(1).position;double lowest=Double.MAX_VALUE;
  for(var p:parts){var d=turn.transform(new org.joml.Vector3f((float)(p.position.x-c.x),(float)(p.position.y-c.y),(float)(p.position.z-c.z)));p.position=c.add(d.x,d.y,d.z);p.orientation.set(turn);p.velocity=velocity;p.angular=tip?roll.add(new Vec3(random.nextGaussian(),random.nextGaussian()*.2,random.nextGaussian()).scale(.03)):Vec3.ZERO;lowest=Math.min(lowest,CompoundCollision.bounds(p.box()).minY);}
  if(!Double.isNaN(groundY)){double lift=groundY+.02-lowest;for(var p:parts)p.position=p.position.add(0,lift,0);}
  snapshot();refresh();
 }

 /**
  * Thrown items (and stacks of blocks) that fly into a limb knock it: the item's momentum goes into that limb, a
  * share into the whole body, and the item bounces off. A dirt block thrown with Q makes it stagger and step; a
  * whole stack can knock it over.
  */
 private void thrownItems(){
  double total=0;for(double m:rig.mass)total+=m;
  for(var item:level().getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,getBoundingBox().inflate(1))){
   Vec3 v=item.getDeltaMovement();if(v.length()<.15)continue;
   Vec3 at=item.position().add(0,item.getBbHeight()/2,0);int hit=-1;double nearest=Double.POSITIVE_INFINITY;
   for(int i=0;i<6;i++){var b=parts.get(i).box();var grown=new CompoundCollision.Box(b.center(),b.axes(),new double[]{b.half()[0]+.15,b.half()[1]+.15,b.half()[2]+.15});
    double f=PhysicalistTargeting.rayFraction(grown,at.subtract(v),at.add(v));if(f<nearest){nearest=f;hit=i;}}
   if(hit<0)continue;
   var stack=item.getItem();double mass=(stack.getItem() instanceof net.minecraft.world.item.BlockItem?1.5:.4)*Math.sqrt(Math.min(stack.getCount(),64));
   Vec3 kick=v.scale(1.2*mass);var limb=parts.get(hit);
   limb.velocity=limited(limb.velocity.add(kick.scale(.6/rig.mass[hit])),3);
   for(var p:parts)p.velocity=limited(p.velocity.add(kick.scale(.4/total)),3);
   item.setDeltaMovement(v.scale(-.25).add(0,.05,0));sleeping=false;quiet=0;
  }
 }
 private void setMob(CompoundTag tag){mob=tag;rig=tag.contains("Type")?Rig.of(tag.getString("Type"),Math.clamp(tag.getDouble("W"),.1,6),Math.clamp(tag.getDouble("H"),.1,6),tag.getBoolean("Blob")):Rig.PLAYER;if(ready){ready=false;parts.clear();joints.clear();}if(!level().isClientSide)entityData.set(MOB,tag);}
 private void ensure(){if(ready)return;ready=true;Vec3 torso=rig.center[1];for(int i=0;i<6;i++)parts.add(new RigidBodyState(position().add(rig.center[i].subtract(torso)),rig.half[i],rig.mass[i]));
  for(int i=0;i<6;i++)if(i!=1){var joint=ElasticJoint.socket(parts.get(1),parts.get(i),rig.torsoAnchor[i],rig.limbAnchor[i],COMPLIANCE[i],DAMPING[i]);double[] range=jointRange(i);joints.add(range!=null?joint.range(range):joint.limit(new Vec3(0,1,0),new Vec3(0,1,0),rig.swing[i]));}
  snapshot();
 }

 private int broken;private final int[] strain=new int[6];private int gripTicks,gripPart=-1;
 /** Anatomical range of a part's joint now (loose once its bone is broken), or null for the plain cone. */
 public double[] jointRange(int part){if(part==1)return null;return (broken>>part&1)!=0?Rig.BROKEN:rig.range(part);}
 public boolean boneBroken(int part){return (broken>>part&1)!=0;}
 /** Bit i set: part i's bone is broken. */
 public int brokenMask(){return broken;}
 /** Breaks the bone of a limb (or the neck): it snaps with a crack and flops loosely from then on. */
 public void breakBone(int part){
  if(part==1||part<0||part>5||boneBroken(part)||rig.range(part)==null)return;ensure();broken|=1<<part;strain[part]=0;
  for(var joint:joints)if(joint.b==parts.get(part)&&joint.range()!=null)joint.range(Rig.BROKEN);
  var limb=parts.get(part);var at=limb.position;
  level().playSound(null,at.x,at.y,at.z,PhysicalistContent.BONE_BREAK.get(),net.minecraft.sounds.SoundSource.NEUTRAL,1.2F,.9F+level().getRandom().nextFloat()*.2F);
  if(level() instanceof ServerLevel server)server.sendParticles(new net.minecraft.core.particles.ItemParticleOption(net.minecraft.core.particles.ParticleTypes.ITEM,new net.minecraft.world.item.ItemStack(net.minecraft.world.item.Items.BONE)),at.x,at.y,at.z,8,.08,.08,.08,.06);
  sleeping=false;quiet=0;
 }
 /**
  * Bones give way when a limb held by the wand is wrenched past its range (or torn out of its socket) for a few
  * ticks in a row: grab someone by the arm, twist it or yank the body about by it, and the arm snaps.
  */
 private void bones(){
  if(gripTicks>0)gripTicks--;else gripPart=-1;
  var torso=parts.get(1);double scale=rig.center[1].y/1.125;
  for(int i=0;i<6;i++){double[] range=jointRange(i);if(range==null||boneBroken(i)){strain[i]=0;continue;}
   double gap=torso.point(rig.torsoAnchor[i]).distanceTo(parts.get(i).point(rig.limbAnchor[i]));
   // The joint holds firm at its limit, so what counts is how far the wand forces the limb past it (or how hard it
   // tugs on a limb that will not follow, or tears it out of its socket), not how far the limb bends: just lifting
   // someone by the arm, the hanging body swings the shoulder up to about 1.1 rad past its range, and that must not
   // snap it (twisting it with the wand, or a sharp turn while holding it, goes well beyond).
   boolean held=gripTicks>0&&gripPart==i;
   boolean wrenched=held&&(gripWrench>1.5||gripTug>1.5*scale||gap>.45*scale);strain[i]=wrenched?strain[i]+1:0;
   if(strain[i]>=3)breakBone(i);}
 }
 private double gripWrench,gripTug;
 /** Strain on a held limb, for tests: {wand twist past range, tug distance, socket gap}. */
 double[] gripStrain(int i){var torso=parts.get(1);return new double[]{gripWrench,gripTug,torso.point(rig.torsoAnchor[i]).distanceTo(parts.get(i).point(rig.limbAnchor[i]))};}
 private static double overshoot(double[] a,double[] range){return Math.max(Math.max(beyond(a[1],range[0],range[1]),beyond(a[0],range[2],range[3])),beyond(a[2],range[4],range[5]));}
 private static double beyond(double v,double lo,double hi){return v<lo?lo-v:v>hi?v-hi:0;}
 /** Limb the wand is holding (-1 for none). */
 public int grippedPart(){return gripTicks>0?gripPart:-1;}
 /**
  * The wand holding one limb by a point on it: that point is pulled to goal and the limb turned to orientation, the
  * rest of the body hangs off it through its joints.
  */
 public void grabLimb(int part,Vec3 local,Vec3 goal,Quaternionf orientation){
  ensure();if(part<0||part>5)return;var p=parts.get(part);
  Quaternionf err=new Quaternionf(orientation).mul(new Quaternionf(p.orientation).conjugate());if(err.w<0)err.set(-err.x,-err.y,-err.z,-err.w);
  double angle=2*Math.acos(Math.min(1,err.w)),sin=Math.sqrt(Math.max(1e-12,1-err.w*err.w));
  p.angular=angle<1e-4?Vec3.ZERO:limited(new Vec3(err.x/sin,err.y/sin,err.z/sin).scale(angle*.5),1);
  Vec3 arm=rotate(orientation,local);
  double[] range=jointRange(part);gripWrench=range==null?0:overshoot(ElasticJoint.angles(parts.get(1).orientation,orientation),range);
  gripTug=goal.distanceTo(p.position.add(rotate(p.orientation,local)));
  p.velocity=GrabController.velocity(goal.subtract(arm).subtract(p.position),p.velocity,PhysicalistConfig.defaults().gravity());
  gripPart=part;gripTicks=3;sleeping=false;quiet=0;
 }
 private static Vec3 rotate(Quaternionf q,Vec3 v){var r=q.transform(new org.joml.Vector3f((float)v.x,(float)v.y,(float)v.z));return new Vec3(r.x,r.y,r.z);}
 /** Parts the wand froze in place (bit i: part i). */
 public int frozenParts(){return getPersistentData().getInt(PhysicalistFreeze.PARTS);}
 private void snapshot(){for(int i=0;i<6;i++){previous[i]=parts.get(i).position;previousQ[i]=new Quaternionf(parts.get(i).orientation);}}
 public Vec3 renderPosition(int i,float partial){ensure();return previous[i].lerp(parts.get(i).position,partial);}
 public Quaternionf renderRotation(int i,float partial){ensure();return new Quaternionf(previousQ[i]).slerp(parts.get(i).orientation,partial);}
 @Override public void tick(){super.tick();ensure();snapshot();
  if(level().isClientSide){if(lerp>0){double alpha=1.0/lerp--;for(int i=0;i<6;i++){parts.get(i).position=parts.get(i).position.lerp(target[i],alpha);parts.get(i).orientation.slerp(targetQ[i],(float)alpha);}}refresh();return;}
  if(++age>=PhysicalistConfig.RAGDOLL_LIFETIME.get()*20){discard();return;}
  if(getDeltaMovement().lengthSqr()>1e-8){for(var p:parts)p.velocity=p.velocity.add(getDeltaMovement());setDeltaMovement(Vec3.ZERO);sleeping=false;quiet=0;}
  thrownItems();bones();
  {int frozen=frozenParts();if(frozen!=0)for(int i=0;i<6;i++)if((frozen>>i&1)!=0){parts.get(i).velocity=Vec3.ZERO;parts.get(i).angular=Vec3.ZERO;}}
  if(dev.physicalist.nativecore.NativeWorlds.enqueue(this))return;
  if(sleeping&&PhysicalistExternalCollisions.available()&&tickCount%5==0&&!PhysicalistExternalCollisions.gather((ServerLevel)level(),this,getBoundingBox().inflate(.1)).isEmpty()){sleeping=false;quiet=0;}
  if(sleeping){if(tickCount%10!=0||supported()){refresh();return;}sleeping=false;quiet=0;}
  long timer=PhysicsMetrics.begin();try{simulate();}finally{PhysicsMetrics.end(timer);}refresh();if(tickCount%2==0)publish();
 }
 /** Resolve invalid overlapping spawn poses without turning depenetration into velocity. */
 public void relaxInitialSelfContacts(){ensure();boolean overlap=false;for(int a=0;a<6;a++)for(int b=a+1;b<6;b++){if(!RagdollSelfCollision.collides(a,b,rig.collidesWithTorso()))continue;var c=RagdollSelfCollision.contact(parts,a,b,0);if(c!=null&&c.depth()>.01)overlap=true;}if(!overlap)return;for(var joint:joints)joint.beginStep();for(int i=0;i<96;i++){for(var joint:joints)joint.solve(1);RagdollSelfCollision.project(parts,rig.collidesWithTorso());}refresh();}
 public void nativeStepFinished(boolean asleep){sleeping=asleep;refresh();if(tickCount%2==0||asleep)publish();}
 private boolean supported(){var l=(ServerLevel)level();for(var p:parts)if(l.getBlockCollisions(this,CompoundCollision.bounds(p.box()).move(0,-.025,0)).iterator().hasNext())return true;return false;}
 private final Vec3[] pinned=new Vec3[6];private final Quaternionf[] pinnedQ=new Quaternionf[6];
 private void simulate(){
  // Frozen parts (Java fallback): held where they are while the rest moves around them.
  {int frozen=frozenParts();for(int i=0;i<6;i++)if((frozen>>i&1)!=0){if(pinned[i]==null){pinned[i]=parts.get(i).position;pinnedQ[i]=new Quaternionf(parts.get(i).orientation);}}else pinned[i]=null;}
  var level=(ServerLevel)level();AABB route=CompoundCollision.bounds(parts.getFirst().box());double maxSpeed=0;for(var p:parts){route=route.minmax(CompoundCollision.bounds(p.box()).expandTowards(p.velocity));maxSpeed=Math.max(maxSpeed,p.velocity.length());}
  route=route.inflate(.5);pausedForChunks=!level.hasChunksAt(net.minecraft.core.BlockPos.containing(route.minX,route.minY,route.minZ),net.minecraft.core.BlockPos.containing(route.maxX,route.maxY,route.maxZ));if(pausedForChunks)return;
  List<CompoundCollision.Box> obstacles=new ArrayList<>();for(var shape:level.getBlockCollisions(this,route))for(var box:shape.toAabbs())obstacles.add(CompoundCollision.box(box));
  var external=PhysicalistExternalCollisions.gather(level,this,route);for(var collider:external)obstacles.add(collider.box());
  var index=new CollisionIndex<>(obstacles,CompoundCollision::bounds);
  int substeps=Math.clamp((int)Math.ceil(maxSpeed/.1),4,16);double dt=1.0/substeps;boolean touched=false;
  for(int step=0;step<substeps;step++){
   for(var p:parts)p.integrate(dt,new Vec3(0,-PhysicalistConfig.defaults().gravity(),0));
   for(var joint:joints)joint.beginStep();
   for(int iteration=0;iteration<16;iteration++){
    for(var joint:joints)joint.solve(dt);
    RagdollSelfCollision.project(parts,rig.collidesWithTorso());
    for(int i=0;i<6;i++)if(pinned[i]!=null){var p=parts.get(i);p.position=pinned[i];p.orientation.set(pinnedQ[i]);p.velocity=Vec3.ZERO;p.angular=Vec3.ZERO;}
    for(var p:parts){var box=p.box();var candidates=index.query(CompoundCollision.bounds(box).inflate(.002));PhysicsMetrics.query(candidates.size());
     for(var obstacle:candidates){var c=CompoundCollision.contact(box,obstacle);if(c==null)continue;touched=true;PhysicsMetrics.contact();p.position=p.position.add(c.normal().scale(Math.min(.2,c.depth()+.0001)));box=p.box();}
    }
   }
   // Split positional projection: only actual force/contact impulses change velocity.
   for(int i=0;i<6;i++){var p=parts.get(i);p.velocity=p.velocity.scale(.997);p.angular=p.angular.scale(.99);
    if(p.velocity.length()>3)p.velocity=p.velocity.normalize().scale(3);if(p.angular.length()>1)p.angular=p.angular.normalize();

   }
   for(int iteration=0;iteration<8;iteration++){
    for(var joint:joints)joint.solveVelocity(1);
    RagdollSelfCollision.velocities(parts,rig.collidesWithTorso());
    worldVelocity(index,external);
   }
  }
  double energy=0;for(var p:parts)energy+=p.velocity.lengthSqr()+p.angular.lengthSqr()*.03;
  if(touched&&external.isEmpty()&&energy<.007){if(++quiet>=40){sleeping=true;for(var p:parts){p.velocity=Vec3.ZERO;p.angular=Vec3.ZERO;}publish();}}else quiet=0;
 }
 private void worldVelocity(CollisionIndex<CompoundCollision.Box> index,java.util.List<PhysicalistExternalCollisions.Collider> external){
  for(var p:parts){
    var box=p.box();for(var obstacle:index.query(CompoundCollision.bounds(box).inflate(.003))){var hit=CompoundCollision.contact(new CompoundCollision.Box(box.center(),box.axes(),new double[]{box.half()[0]+.002,box.half()[1]+.002,box.half()[2]+.002}),obstacle);if(hit==null)continue;
     Vec3 arm=hit.point().subtract(p.position),n=hit.normal();Vec3 shipVelocity=Vec3.ZERO;PhysicalistExternalCollisions.Collider ext=null;
     for(var candidate:external)if(candidate.box()==obstacle){ext=candidate;shipVelocity=candidate.velocity();break;}
     double closing=p.pointVelocity(hit.point()).subtract(shipVelocity).dot(n),weight=p.inverseMass+arm.cross(n).dot(p.inverseInertia(arm.cross(n)));
     if(closing<0&&weight>0){Vec3 impulse=n.scale(-closing/weight);p.impulse(impulse,hit.point());if(ext!=null&&ext.reaction()!=null)ext.reaction().accept(hit.point(),impulse);}
     Vec3 tangent=p.velocity.subtract(shipVelocity);tangent=tangent.subtract(n.scale(tangent.dot(n)));p.velocity=p.velocity.subtract(tangent.scale(.02));p.angular=p.angular.scale(.99);
    }
  }
 }
 private void refresh(){Vec3 center=parts.get(1).position;setPos(center);AABB bounds=CompoundCollision.bounds(parts.getFirst().box());for(var p:parts)bounds=bounds.minmax(CompoundCollision.bounds(p.box()));setBoundingBox(bounds.inflate(.02));}
 private CompoundTag saveOwner(){var tag=new CompoundTag();tag.putUUID("Id",owner.getId());tag.putString("Name",owner.getName());var textures=new ListTag();for(var property:owner.getProperties().get("textures")){var p=new CompoundTag();p.putString("Value",property.value());if(property.signature()!=null)p.putString("Signature",property.signature());textures.add(p);}tag.put("Textures",textures);return tag;}
 private void readOwner(CompoundTag tag){if(!tag.hasUUID("Id"))return;String name=tag.getString("Name");owner=new GameProfile(tag.getUUID("Id"),name.isBlank()?"Ragdoll":name.substring(0,Math.min(16,name.length())));var textures=tag.getList("Textures",Tag.TAG_COMPOUND);for(int i=0;i<Math.min(4,textures.size());i++){var p=textures.getCompound(i);if(p.getString("Value").length()<=16384)owner.getProperties().put("textures",new com.mojang.authlib.properties.Property("textures",p.getString("Value"),p.contains("Signature")?p.getString("Signature"):null));}}
 private CompoundTag state(){var tag=new CompoundTag();tag.put("Owner",saveOwner());var list=new ListTag();for(var p:parts){var t=new CompoundTag();t.putDouble("X",p.position.x-getX());t.putDouble("Y",p.position.y-getY());t.putDouble("Z",p.position.z-getZ());t.putFloat("QX",p.orientation.x);t.putFloat("QY",p.orientation.y);t.putFloat("QZ",p.orientation.z);t.putFloat("QW",p.orientation.w);t.putDouble("VX",p.velocity.x);t.putDouble("VY",p.velocity.y);t.putDouble("VZ",p.velocity.z);t.putDouble("AX",p.angular.x);t.putDouble("AY",p.angular.y);t.putDouble("AZ",p.angular.z);list.add(t);}tag.put("Parts",list);tag.putInt("Age",age);return tag;}
 private void publish(){entityData.set(POSE,state());}
 private void readState(CompoundTag tag,boolean client){ensure();readOwner(tag.getCompound("Owner"));var list=tag.getList("Parts",Tag.TAG_COMPOUND);if(list.size()!=6)return;age=Math.clamp(tag.getInt("Age"),0,12000);
  boolean first=target[0]==null;for(int i=0;i<6;i++){var t=list.getCompound(i);Vec3 pos=position().add(t.getDouble("X"),t.getDouble("Y"),t.getDouble("Z"));Quaternionf q=new Quaternionf(t.getFloat("QX"),t.getFloat("QY"),t.getFloat("QZ"),t.getFloat("QW"));if(!RigidBodyState.finite(pos)||!q.isFinite()||q.lengthSquared()<.5)continue;
   target[i]=pos;targetQ[i]=q.normalize();var p=parts.get(i);if(!client||first){p.position=pos;p.orientation.set(targetQ[i]);}p.velocity=limited(new Vec3(t.getDouble("VX"),t.getDouble("VY"),t.getDouble("VZ")),3);p.angular=limited(new Vec3(t.getDouble("AX"),t.getDouble("AY"),t.getDouble("AZ")),1);
  }lerp=3;if(first)snapshot();refresh();
 }
 private static Vec3 limited(Vec3 v,double cap){if(!RigidBodyState.finite(v))return Vec3.ZERO;return v.length()>cap?v.normalize().scale(cap):v;}
 @Override public void onSyncedDataUpdated(EntityDataAccessor<?> key){super.onSyncedDataUpdated(key);if(!level().isClientSide)return;if(MOB.equals(key))setMob(entityData.get(MOB));if(POSE.equals(key))readState(entityData.get(POSE),true);}
 @Override protected void addAdditionalSaveData(CompoundTag tag){ensure();tag.put("Ragdoll",state());tag.put("Mob",mob);tag.putInt("Broken",broken);}
 @Override protected void readAdditionalSaveData(CompoundTag tag){setMob(tag.getCompound("Mob"));readState(tag.getCompound("Ragdoll"),false);broken=tag.getInt("Broken")&0b111101;for(var joint:joints)for(int i=0;i<6;i++)if(joint.b==parts.get(i)&&joint.range()!=null)joint.range(jointRange(i));publish();}
 @Override public boolean isPickable(){return true;}
 /** A hit shoves the ragdoll away from the attacker, hardest at the limb that was hit. */
 @Override public boolean hurt(net.minecraft.world.damagesource.DamageSource source,float amount){
  if(level().isClientSide||isInvulnerableTo(source))return false;ensure();Entity by=source.getEntity(),direct=source.getDirectEntity();
  // An arrow or a snowball pushes along its flight, not along where its shooter happens to look now.
  boolean flying=direct!=null&&direct!=by&&direct.getDeltaMovement().lengthSqr()>1e-4;
  Vec3 direction=flying?direct.getDeltaMovement():by instanceof LivingEntity living?living.getLookAngle():by!=null?position().subtract(by.position()):new Vec3(0,1,0);
  direction=new Vec3(direction.x,Math.max(direction.y,0)*.3+.05,direction.z);if(!RigidBodyState.finite(direction)||direction.lengthSqr()<1e-8)direction=new Vec3(0,1,0);
  Vec3 push=direction.normalize().scale(Math.min(.5,.14+.02*amount));int hit=1;
  if(flying){Vec3 from=direct.position().subtract(direct.getDeltaMovement().scale(2)),to=direct.position().add(direct.getDeltaMovement().scale(2));double nearest=Double.POSITIVE_INFINITY;for(int i=0;i<parts.size();i++){double f=PhysicalistTargeting.rayFraction(parts.get(i).box(),from,to);if(f<nearest){nearest=f;hit=i;}}}
  else if(by instanceof Player player){Vec3 eye=player.getEyePosition(),end=eye.add(player.getLookAngle().scale(8));double nearest=Double.POSITIVE_INFINITY;for(int i=0;i<parts.size();i++){double f=PhysicalistTargeting.rayFraction(parts.get(i).box(),eye,end);if(f<nearest){nearest=f;hit=i;}}}
  for(int i=0;i<parts.size();i++)parts.get(i).velocity=parts.get(i).velocity.add(push.scale(i==hit?1.6:.8));
  sleeping=false;quiet=0;return true;
 }
 @Override public void physicalistDrag(Player player,Vec3 goal){ensure();Vec3 shift=GrabController.velocity(goal.subtract(parts.get(1).position),parts.get(1).velocity,physicalistBody().profile().gravity()).subtract(parts.get(1).velocity);for(var p:parts)p.velocity=p.velocity.add(shift);sleeping=false;quiet=0;}
 private final PhysicsBody adapter=new PhysicsBody(){
  public Entity entity(){return PlayerRagdollEntity.this;}public List<CompoundCollision.Box> collisionBoxes(){ensure();return parts.stream().map(RigidBodyState::box).toList();}
  public Vec3 forward(){return new Vec3(0,0,1);}public Vec3 up(){return new Vec3(0,1,0);}public Vec3 angularVelocity(){ensure();return parts.get(1).angular;}
  public void setAngularVelocity(Vec3 angular){ensure();for(var p:parts)p.angular=angular;}
  public void rotate(Vec3 angular,double fraction){ensure();Vec3 center=parts.get(1).position;Quaternionf q=new Quaternionf().rotateXYZ((float)(angular.x*fraction),(float)(angular.y*fraction),(float)(angular.z*fraction));for(var p:parts){var v=q.transform(new org.joml.Vector3f((float)(p.position.x-center.x),(float)(p.position.y-center.y),(float)(p.position.z-center.z)));p.position=center.add(v.x,v.y,v.z);p.orientation.premul(q).normalize();}sleeping=false;quiet=0;refresh();publish();}
  public double aerodynamicMass(){double total=0;for(double m:rig.mass)total+=m;return total;}
 };
 @Override public PhysicsBody physicalistBody(){return adapter;}
}

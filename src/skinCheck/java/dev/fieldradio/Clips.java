package dev.fieldradio;
import java.util.zip.ZipFile;
import dev.kosmx.playerAnim.core.data.gson.AnimationSerializing;
import dev.kosmx.playerAnim.api.layered.KeyframeAnimationPlayer;

public class Clips {
 private static void verifyAimTransform(net.minecraft.client.model.geom.ModelPart arm, String clip) {
  var orientation = new org.joml.Quaternionf().rotationZYX(arm.zRot, arm.yRot, arm.xRot);
  var original = orientation.transform(new org.joml.Vector3f(0, 10, 0)).add(arm.x, arm.y - 2, arm.z);
  float yaw = 1.1f, pitch = -.25f;
  var expected = new org.joml.Quaternionf().rotationYXZ(yaw, pitch, 0).transform(original);
  TaczMotion.followAim(arm, pitch, yaw);
  var actual = new org.joml.Quaternionf().rotationZYX(arm.zRot, arm.yRot, arm.xRot)
    .transform(new org.joml.Vector3f(0, 10, 0)).add(arm.x, arm.y - 2, arm.z);
  if (actual.distance(expected) > .001f) throw new AssertionError("Hand tracking during " + clip);
 }

 private static void verifyRecoil() {
  var arm = new net.minecraft.client.model.geom.ModelPart(java.util.List.of(), java.util.Map.of());
  arm.setPos(-5, 2, 0);
  arm.setRotation(-1.57f, 0, 0);
  var original = new org.joml.Vector3f(arm.x, arm.y, arm.z);
  TaczMotion.recoil(arm, 0, 1, 0);
  if (new org.joml.Vector3f(arm.x, arm.y, arm.z).distance(original) > .001f)
   throw new AssertionError("Recoil at rest");
  TaczMotion.recoil(arm, 1, 1, 0);
  if (arm.z < 1.5f || arm.xRot >= -1.6f) throw new AssertionError("Missing shot kick");
 }

 public static void main(String[] args) throws Exception {
  verifyRecoil();
  try(var z=new ZipFile(args[0])) {
  int count=0;
  for(var e:z.stream().filter(e->e.getName().endsWith(".player_animation.json")).toList()) {
   var clips=AnimationSerializing.deserializeAnimation(z.getInputStream(e));
   for(var clip:clips) {
    var name=String.valueOf(clip.extraData.get("name"));
    if(!name.endsWith("_upper"))continue;
    int seen=0;
    for(int tick=0;tick<clip.endTick;tick++) {
     var a=new KeyframeAnimationPlayer(clip,tick);
     a.setupAnim(.5f);
     for(String bone:new String[]{"rightArm","leftArm"}) {
      var m=new net.minecraft.client.model.geom.ModelPart(java.util.List.of(),java.util.Map.of());
      TaczMotion.arm(a,.5f,bone,m);
      if(!Float.isFinite(m.x+m.y+m.z+m.xRot+m.yRot+m.zRot))throw new AssertionError(name);
      if(m.xRot!=0)seen++;
      if (name.equals("walk_upper") || name.equals("aim_upper")) verifyAimTransform(m, name);
     }
    }
    if(seen==0)throw new AssertionError(name);
    count++;
   }
  }
  if(count<20)throw new AssertionError(count);
  System.out.println("Validated upper clips: "+count);
  }
 }
}

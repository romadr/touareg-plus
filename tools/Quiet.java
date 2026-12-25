// Build-time only, for the pinned integration classes. No ASM or host code
// ships on the unit. Keep navigation inputs, drop the old lab recorders.
import java.nio.file.*;
import java.util.*;
import java.util.function.Predicate;
import jdk.internal.org.objectweb.asm.*;
import jdk.internal.org.objectweb.asm.tree.*;
import static jdk.internal.org.objectweb.asm.Opcodes.*;

public class Quiet {
    static MethodNode method(ClassNode c,String name) {
        var found=c.methods.stream().filter(m->m.name.equals(name)).toList();
        if(found.size()!=1)throw new IllegalStateException(c.name+"."+name);
        return found.get(0);
    }
    static AbstractInsnNode find(MethodNode m,Predicate<AbstractInsnNode> test) {
        for(var n:m.instructions)if(test.test(n))return n;
        throw new IllegalStateException(m.name);
    }
    static AbstractInsnNode field(MethodNode m,String name) {
        return find(m,n->n instanceof FieldInsnNode f && f.name.equals(name));
    }
    // Leave the original int/boolean on the operand stack. In particular,
    // never make an additional call into a VW service to populate the log.
    static void observe(MethodNode m,AbstractInsnNode value,String field) {
        var store=new InsnList();
        store.add(new InsnNode(DUP));
        store.add(new FieldInsnNode(PUTSTATIC,"vwcn/CarPlayWindow",field,"I"));
        m.instructions.insert(value,store);
    }
    // Preserve all labels including incoming branches and try/catch boundaries.
    static void cut(MethodNode m,AbstractInsnNode first,AbstractInsnNode end) {
        for(var p=first;p!=end;){
            var next=p.getNext();
            if(p.getOpcode()>=0)m.instructions.remove(p);
            p=next;
        }
    }
    static void truncate(MethodNode m,AbstractInsnNode from) {
        cut(m,from,null);
        m.instructions.add(new InsnNode(RETURN));
    }
    static void dropInit(ClassNode c,String name) {
        var init=method(c,"<clinit>");
        cut(init,init.instructions.getFirst(),field(init,name).getNext());
        if(!c.fields.removeIf(f->f.name.equals(name)))throw new IllegalStateException(name);
    }
    static void clean(ClassNode c) {
        switch(c.name){
        case "vwcn/Bridge" -> {
            // run() uses Y5.cycle. Remove the unreachable legacy file scanner.
            c.methods.remove(method(c,"loopOnce"));
            c.methods.remove(method(c,"disabled"));
            dropInit(c,"USB_OFF");
            c.fields.removeIf(f->Set.of("OFF_FLAG","HUD_FULL","HUD_SIGN").contains(f.name));
        }
        case "vwcn/NoRGCarPlay" -> {
            // The old gate relied on a permanent file created at boot. Preserve
            // the delegate and all other service methods, including phone calls.
            var m=method(c,"isCarPlayRouteGuidanceActive");
            var flag=field(m,"FLAG");
            if(!(flag.getNext() instanceof MethodInsnNode test) ||
                    !test.owner.equals("java/io/File") || !test.name.equals("exists") ||
                    test.getNext().getOpcode()!=IFEQ)throw new IllegalStateException("RG gate");
            var delegate=field(m,"d").getPrevious();
            if(delegate.getOpcode()!=ALOAD || flag!=m.instructions.getFirst())
                throw new IllegalStateException("RG delegate");
            cut(m,flag,delegate);
            var init=method(c,"<clinit>");
            if(field(init,"FLAG").getNext().getOpcode()!=RETURN)throw new IllegalStateException("RG flag");
            dropInit(c,"FLAG");
            for(String name:List.of("isCarPlayActive","isCarPlayRouteGuidanceActive")){
                var getter=method(c,name);
                var value=find(getter,n->n instanceof MethodInsnNode call && call.getOpcode()==INVOKEINTERFACE &&
                    call.name.equals(name) && call.desc.equals("()Z"));
                if(getter==m){
                    // Keep the single VW call so a real stop is distinguishable
                    // from an active route hidden from the cluster.
                    getter.instructions.insert(value,new MethodInsnNode(INVOKESTATIC,
                        "vwcn/CarPlayWindow","filterGuidance","(Z)Z",false));
                }else observe(getter,value,"lastActive");
            }
        }
        case "vwcn/Dash" -> {
            c.fields.removeIf(f->f.name.equals("LOG_ON"));
            var run=method(c,"run");
            var marker=find(run,n->n instanceof LdcInsnNode l && "/tmp/vwcn_log_on".equals(l.cst));
            var start=marker.getPrevious().getPrevious();
            if(start.getOpcode()!=NEW)throw new IllegalStateException("Dash marker");
            cut(run,start,field(run,"hold"));
            var log=method(c,"logLine");
            log.tryCatchBlocks.clear();
            truncate(log,log.instructions.getFirst());
        }
        case "vwcn/Y5Country" -> {
            // Only the debug lease. Leave country selection and WLAN logic intact.
            dropInit(c,"lease");
            var poll=method(c,"poll");
            var start=field(poll,"lease").getPrevious();
            var end=find(poll,n->n instanceof VarInsnNode v && v.getOpcode()==ISTORE && v.var==4);
            if(start.getOpcode()!=LLOAD)throw new IllegalStateException("country lease");
            cut(poll,start,end);
            poll.instructions.insertBefore(end,new InsnNode(ICONST_0));
            var fast=find(poll,n->n instanceof LdcInsnNode l && Long.valueOf(5000).equals(l.cst));
            poll.instructions.insertBefore(fast,new FieldInsnNode(GETSTATIC,c.name,"candidate","Ljava/lang/String;"));
            poll.instructions.set(fast,new MethodInsnNode(INVOKESTATIC,"vwcn/WlanCadence","interval","(Ljava/lang/String;)J",false));
        }
        case "vwcn/Y5Wifi" -> {
            // report() holds the original service lock. Keep timeouts, retry
            // limits, two-fix country confirmation and all DSI writes intact.
            var report=method(c,"report");
            if((report.access&ACC_SYNCHRONIZED)==0)throw new IllegalStateException("WLAN report");
            var snapshot=new InsnList();
            for(String name:List.of("sent","result","allowed","status","waiting","unresolved","late")){
                var f=c.fields.stream().filter(x->x.name.equals(name)).findFirst().orElseThrow();
                snapshot.add(new VarInsnNode(ALOAD,0));
                snapshot.add(new FieldInsnNode(GETFIELD,c.name,name,f.desc));
            }
            snapshot.add(new MethodInsnNode(INVOKESTATIC,"vwcn/WlanCadence","sample","(Ljava/lang/String;IIIZZZ)V",false));
            report.instructions.insert(snapshot);
        }
        case "vwcn/Y5Trace" -> {
            var changed=method(c,"bapValueChanged");
            var info=find(changed,n->n instanceof FieldInsnNode f && f.getOpcode()==GETFIELD &&
                f.owner.endsWith("/InfoStates_Status") && f.name.equals("states") && f.desc.equals("I"));
            observe(changed,info,"lastInfo");
            // The HUD consumes seen/values. Only the discarded text trace used the queue.
            var init=method(c,"<init>");
            truncate(init,field(init,"seen").getNext());
            var record=method(c,"record");
            var first=field(record,"count").getPrevious();
            if(first.getOpcode()!=ALOAD)throw new IllegalStateException("trace queue");
            truncate(record,first);
            c.fields.removeIf(f->Set.of("queue","times","head","count","lost").contains(f.name));
            c.methods.remove(method(c,"next"));
            c.methods.remove(method(c,"drain"));
        }
        }
        for(var m:c.methods)for(var ins:m.instructions.toArray()){
            if(!(ins instanceof MethodInsnNode call))continue;
            if(call.owner.equals("vwcn/Y5Trace") && call.name.equals("drain")){
                m.instructions.set(call,new InsnNode(POP));
            }else if(call.owner.equals("vwcn/Y53Probe") || call.owner.equals("vwcn/DriveLog")){
                if(call.getOpcode()!=INVOKESTATIC || !call.desc.endsWith(")V"))
                    throw new IllegalStateException(call.name);
                var args=Type.getArgumentTypes(call.desc);
                for(int i=args.length-1;i>=0;i--)
                    m.instructions.insertBefore(call,new InsnNode(args[i].getSize()==2?POP2:POP));
                m.instructions.remove(call);
            }
        }
    }
    public static void main(String[] args)throws Exception{
        for(String file:args){
            Path path=Path.of(file);
            var c=new ClassNode();
            new ClassReader(Files.readAllBytes(path)).accept(c,ClassReader.SKIP_DEBUG);
            if(c.version!=V1_4)throw new IllegalStateException(c.name+" version "+c.version);
            clean(c);
            var writer=new ClassWriter(ClassWriter.COMPUTE_MAXS);
            c.accept(writer);
            Files.write(path,writer.toByteArray());
        }
    }
}

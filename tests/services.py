"""Local services for the P2869 runtime replay."""

def extend(tmp, stubs):
    stubs['org/dsi/ifc/base/DSIBase.java']='''package org.dsi.ifc.base;
    public interface DSIBase {
        void setNotification(int[] keys,DSIListener observer);
        void clearNotification(int[] keys,DSIListener observer);
    }'''
    classes={
        'graphics.Color':'class Color {}',
        'graphics.image.ScaleImage':'class ScaleImage {public String file;public int id=-1;public void setImageId(int i){id=i;}public void setFileIdentifier(String s){file=s;}}',
        'graphics.image.Image':'class Image {public ScaleImage image;public Image(ScaleImage s){image=s;}}',
        'cio.framework.CioIdService':'interface CioIdService { long getCioVisualizationId(String a,String b,String c,String d); }',
        'cio.framework.CioIntentVisualization':'interface CioIntentVisualization {de.vw.mib.graphics.image.Image[] getIcons();}',
        'cio.framework.CioVisualizationService':'''interface CioVisualizationService {
            CioIntentVisualization getVisualization(long id);void load(CioIdService ids);void loadDone();
        }''',
        'appui.cio.CioVisualizationRegister':'''interface CioVisualizationRegister {
            void registerRelayService(String a,String b,de.vw.mib.cio.framework.CioVisualizationService service);
            void unregisterRelayService(String a,String b);
        }''',
        'cio.CioIntentVisualizationImpl':'''class CioIntentVisualizationImpl implements de.vw.mib.cio.framework.CioIntentVisualization {
            public static final CioIntentVisualizationImpl NOT_AVAILABLE=null;
            private final de.vw.mib.graphics.image.Image[] icons;
            public CioIntentVisualizationImpl(Color[] a,de.vw.mib.graphics.image.Image[] b,Color[] c,Color[] d,
                String e,Color[] f,Color[] g){icons=b;}
            public de.vw.mib.graphics.image.Image[] getIcons(){return icons;}
        }'''
    }
    for name,body in classes.items():
        stubs['de/vw/mib/'+name.replace('.','/')+'.java']='package de.vw.mib.'+name.rsplit('.',1)[0]+'; import de.vw.mib.graphics.Color; public '+body
    fake=tmp/'data/wavplay1'
    fake.write_text('''#!/bin/sh
[ "$#" = 1 ] && [ -f "$1" ] || exit 2
cp "$1" data/sample.wav || exit 3
[ ! -e data/fail ] || exit 7
if [ -e data/hang ]; then exec sleep 12; fi
exit 0
''')
    fake.chmod(0o700)

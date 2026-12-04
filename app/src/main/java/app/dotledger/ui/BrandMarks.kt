package app.dotledger.ui

import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.dotledger.model.Account
import app.dotledger.ui.theme.N

/** Original vector interpretations of the supplied bank marks, sampled into Nothing-style dots. */
private fun brandPoints(account: Account): List<Offset> {
    val fills=mutableListOf<Path>()
    fun polygon(vararg xy:Float) { fills+=Path().apply{moveTo(xy[0],xy[1]);for(i in 2 until xy.size step 2)lineTo(xy[i],xy[i+1]);close()} }
    fun stroke(width:Float, build:Path.()->Unit) {
        val source=Path().apply(build)
        val paint=Paint().apply{style=Paint.Style.STROKE;strokeWidth=width;strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
        fills+=Path().also{paint.getFillPath(source,it)}
    }
    when(account) {
        Account.BKASH -> {
            polygon(15f,5f,57f,10f,47f,34f)
            polygon(59f,11f,78f,36f,49f,34f)
            polygon(49f,36f,77f,38f,53f,50f)
            polygon(45f,35f,51f,49f,34f,61f)
            polygon(78f,36f,85f,23f,96f,20f,92f,31f)
            polygon(88f,21f,95f,20f,99f,26f,87f,26f)
        }
        Account.EBL -> {
            stroke(5f) { moveTo(42f,10f);cubicTo(28f,0f,9f,11f,18f,19f);cubicTo(24f,24f,32f,17f,31f,15f)
                moveTo(30f,22f);cubicTo(11f,24f,5f,42f,18f,45f);cubicTo(27f,47f,35f,37f,39f,34f) }
            stroke(5f) { moveTo(50f,5f);lineTo(44f,45f)
                moveTo(50f,13f);cubicTo(66f,0f,80f,14f,53f,28f)
                moveTo(53f,28f);cubicTo(74f,16f,83f,38f,50f,44f) }
            stroke(4f) {moveTo(12f,55f);lineTo(88f,39f)}
        }
        Account.DBBL -> {
            stroke(2f) {addOval(RectF(2f,10f,98f,55f),Path.Direction.CW)}
            stroke(6f) {moveTo(59f,11f);cubicTo(8f,22f,11f,42f,42f,54f)}
            stroke(5f) {moveTo(67f,12f);cubicTo(27f,25f,28f,39f,55f,54f)}
            stroke(5f) {moveTo(74f,13f);cubicTo(45f,26f,44f,39f,68f,53f)}
        }
        else -> return emptyList()
    }
    val regions=fills.map{Region().apply{setPath(it,Region(0,0,102,66))}}
    return buildList {
        for(y in 1..64 step 3) for(x in 1..100 step 3) if(regions.any{it.contains(x,y)})add(Offset(x.toFloat(),y.toFloat()))
    }
}

@Composable
fun BrandMark(account:Account,modifier:Modifier=Modifier,color:Color=N.c.dim) {
    val points=remember(account){brandPoints(account)}
    Canvas(modifier.clearAndSetSemantics{}) {
        if(points.isEmpty()) {
            val icon=if(account==Account.PHONE)DotIcons.PHONE else DotIcons.DATA
            val step=minOf(size.width,size.height)/9
            val start=Offset((size.width-step*7)/2,(size.height-step*7)/2)
            for(y in icon.indices)for(x in icon[y].indices)if(icon[y][x]=='#')drawCircle(color,step*.3f,start+Offset((x+.5f)*step,(y+.5f)*step))
        } else {
            val scale=minOf(size.width/102,size.height/66)
            val start=Offset((size.width-scale*102)/2,(size.height-scale*66)/2)
            points.forEach{drawCircle(color,scale*.95f,start+it*scale)}
        }
    }
}

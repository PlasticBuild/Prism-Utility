// SPDX-License-Identifier: GPL-3.0-only
package com.plasticbuild.prism;

import android.app.AlertDialog;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import java.util.Locale;

final class ToolHelp {
    record Info(String description,String input,String output,int from,int to){}
    static Info media(int n){
        return switch(n){
            case 0 -> new Info("Change the video format, codec, resolution, frame rate or quality.","MP4","MKV",6,6);
            case 1 -> new Info("Keep selected time ranges or remove unwanted parts of a video.","0–60 s","10–30 s",6,1);
            case 2 -> new Info("Combine multiple video clips in the order you choose.","Clips A + B","One video",2,6);
            case 3 -> new Info("Change playback speed, optionally with interpolated frames for smoother slow motion.","1×","0.5×",6,3);
            case 4 -> new Info("Play the selected video frames in reverse order.","A → B → C","C → B → A",6,4);
            case 5 -> new Info("Reduce a video's size by changing quality, bitrate, resolution or codec.","Large video","Smaller video",6,5);
            case 6 -> new Info("Attach an intro or outro clip to your main video.","Intro + clip","Full video",2,6);
            case 7 -> new Info("Extract the sound track from a video into an audio file.","Video","Audio",6,8);
            case 8 -> new Info("Convert an audio file to another format, bitrate, sample rate or channel layout.","WAV","MP3",8,8);
            case 9 -> new Info("Keep or remove chosen time ranges from an audio recording.","0–60 s","10–30 s",8,9);
            case 10 -> new Info("Join selected audio recordings in order.","Audio A + B","One audio file",10,8);
            default -> new Info("Encode video with AV1 to obtain smaller files at comparable visual quality. Choose MP4, MKV or WebM.","Video","AV1",6,6);
        };
    }
    static Info pdf(String[] row){
        String title=row[1],path=row[2],group=row[0];
        String from="PDF",to="Edited PDF";int f=24,t=24;
        if(group.equals("Convert to PDF")){from=title.replace(" to PDF","");f=from.matches("Images|JPG|PNG|BMP|HEIC|WebP|TIFF|PSD|SVG")?25:24;to="PDF";}
        else if(group.equals("Convert from PDF")){to=title.replaceFirst("^PDFs? to ","");t=to.matches("JPG|PNG|BMP|WebP|TIFF|SVG")?25:24;}
        else if(path.equals("merge-pdf.html")||path.equals("alternate-merge.html")){from="PDF A + B";to="One PDF";f=2;}
        else if(path.equals("split-pdf.html")||path.equals("extract-pages.html")){from="Pages 1–5";to="Pages 2–3";t=1;}
        else if(path.contains("compress")){from="Large PDF";to="Smaller PDF";t=5;}
        else if(group.equals("Annotate & sign"))t=28;
        else if(group.equals("Security & information")){t=32;if(path.startsWith("view-")||path.startsWith("validate-"))to="Details";}
        else if(group.equals("Color & appearance"))t=31;
        if(path.equals("ocr-pdf.html")){from="Scanned page";to="Searchable PDF";f=25;t=24;}
        return new Info(row[3],from,to,f,t);
    }
    static Info pine(Utility u){
        String op=u.getOp().name(),g=u.getGroup();
        boolean image=u.getImage(),file=g.equals("Files");
        String input=image?"Image":file?"File":g.equals("Colors")?"Color":g.equals("Numbers & dates")?"Values":"Input";
        String output=image?"Edited image":file?"Output file":"Result";
        int f=image?25:file?12:g.equals("Colors")?31:26,t=f;
        String description=switch(op){
            case "TEXT_STATS" -> "Count words, characters and lines in your text.";
            case "UPPERCASE" -> "Convert letters to uppercase.";
            case "LOWERCASE" -> "Convert letters to lowercase.";
            case "TITLECASE" -> "Capitalize the words of a title.";
            case "SENTENCE_CASE" -> "Capitalize the beginning of sentences.";
            case "SWAPCASE" -> "Switch uppercase letters to lowercase and vice versa.";
            case "REVERSE_TEXT" -> "Reverse the character order of text.";
            case "TRIM_LINES" -> "Remove leading and trailing spaces from each line.";
            case "COLLAPSE_WHITESPACE" -> "Replace runs of whitespace with a single space.";
            case "REMOVE_EMPTY_LINES" -> "Remove blank lines.";
            case "SORT_LINES" -> "Sort lines alphabetically.";
            case "NATURAL_SORT_LINES" -> "Sort text and embedded numbers in natural order, such as item2 before item10.";
            case "NUMERIC_SORT_LINES" -> "Sort lines by their numeric value.";
            case "REVERSE_LINES" -> "Reverse the order of lines.";
            case "SHUFFLE_LINES" -> "Randomly rearrange lines.";
            case "UNIQUE_LINES" -> "Keep one occurrence of each distinct line.";
            case "DUPLICATE_LINES" -> "Find lines that occur more than once.";
            case "NUMBER_LINES" -> "Add sequential numbers at the start of each line.";
            case "PREFIX_LINES" -> "Add your chosen text before each line.";
            case "SUFFIX_LINES" -> "Add your chosen text after each line.";
            case "JOIN_LINES" -> "Combine lines using a chosen separator.";
            case "SPLIT_TEXT" -> "Break text into lines at a chosen separator.";
            case "REPLACE_TEXT" -> "Find and replace matching text.";
            case "COUNT_OCCURRENCES" -> "Count occurrences of a search term.";
            case "COMPARE_LINES" -> "Compare two lists to identify matching and differing lines.";
            case "BASE64_ENCODE" -> file?"Encode the contents of a binary file as Base64 text.":"Encode text as Base64.";
            case "BASE64_DECODE" -> file?"Decode a Base64 text file into its original binary bytes.":"Decode Base64 into readable text.";
            case "URL_ENCODE" -> "Escape characters for use in a URL or query string.";
            case "URL_DECODE" -> "Decode percent-escaped URL text.";
            case "JSON_FORMAT" -> "Indent JSON to make its structure easier to read.";
            case "JSON_MINIFY" -> "Remove unnecessary whitespace from JSON.";
            case "JSON_VALIDATE" -> "Check JSON syntax and report validation results.";
            case "HASH" -> "Calculate a one-way text digest using your selected hash algorithm.";
            case "STATISTICS" -> "Calculate descriptive statistics from a list of numbers.";
            case "SORT_NUMBERS" -> "Put numeric values in ascending or descending order.";
            case "NUMBER_BASE" -> "Convert integers between number bases such as decimal and hexadecimal.";
            case "GCD_LCM" -> "Find greatest common divisors and least common multiples.";
            case "PRIME_FACTORS" -> "Break a whole number into its prime factors.";
            case "DATE_ADD" -> "Add or subtract a number of days from a date.";
            case "DATE_DIFFERENCE" -> "Calculate how many days separate two dates.";
            case "COLOR_CONVERT" -> "Convert a hex color to other color representations.";
            case "COLOR_COMPLEMENT" -> "Calculate the complementary color.";
            case "COLOR_LIGHTEN" -> "Increase a color's lightness.";
            case "COLOR_DARKEN" -> "Reduce a color's lightness.";
            case "COLOR_BLEND" -> "Blend two colors in a chosen proportion.";
            case "COLOR_CONTRAST" -> "Calculate the contrast ratio between two colors.";
            case "RANDOM_INTEGERS" -> "Generate random integers between chosen limits.";
            case "RANDOM_PASSWORD" -> "Generate a random password of a specified length.";
            case "RANDOM_UUID" -> "Generate universally unique identifiers.";
            case "PICK_RANDOM" -> "Randomly select one or more items from a list.";
            case "RANDOM_GAUSSIAN" -> "Generate numbers drawn from a normal distribution.";
            case "RANDOM_STRING" -> "Generate random text from a chosen character set.";
            case "RANDOM_COLOR" -> "Generate random color values.";
            case "SPLIT_PARTS" -> "Split a file into a chosen number of binary parts.";
            case "SPLIT_BYTES" -> "Split a file into chunks using a chosen byte size.";
            case "JOIN" -> "Combine binary files in the selected order.";
            case "RANDOM_BINARY" -> "Generate a binary file containing random bytes.";
            case "ROTATE" -> "Rotate an image by a chosen angle.";
            case "FLIP" -> "Mirror an image horizontally or vertically.";
            case "RESIZE" -> "Change image dimensions in pixels.";
            case "CROP" -> "Keep a rectangular region of an image.";
            case "INVERT" -> "Invert the colors of each image pixel.";
            case "GRAYSCALE" -> "Convert an image to shades of gray.";
            case "SEPIA" -> "Give an image a warm sepia tone.";
            case "BRIGHTNESS" -> "Adjust overall image brightness.";
            case "CONTRAST" -> "Adjust the difference between dark and bright tones.";
            case "SATURATION" -> "Adjust color intensity.";
            case "VIBRANCE" -> "Adjust the intensity of less saturated colors.";
            case "EXPOSURE" -> "Adjust brightness in photographic exposure stops.";
            case "GAMMA" -> "Adjust midtone brightness using gamma correction.";
            case "HUE" -> "Shift image hues around the color wheel.";
            case "CHANNELS" -> "Adjust the red, green and blue channels independently.";
            case "COLORIZE" -> "Tint an image with a chosen color.";
            case "DUOTONE" -> "Map shadows and highlights to two selected colors.";
            case "THRESHOLD" -> "Map pixels to black or white using a brightness threshold.";
            case "POSTERIZE" -> "Reduce the number of tonal levels in an image.";
            case "SOLARIZE" -> "Invert tones above a selected threshold.";
            case "CLIP" -> "Clip extreme tonal values.";
            case "NOISE" -> "Add a grain or noise effect.";
            case "BLUR" -> "Soften details using the chosen blur radius.";
            case "SHARPEN" -> "Enhance the appearance of fine edges.";
            case "EMBOSS" -> "Create a raised, relief-like appearance.";
            case "COLOR_EMBOSS" -> "Apply an embossed effect while retaining color.";
            case "EDGES" -> "Detect and display strong image edges.";
            case "EDGE_ENHANCE" -> "Emphasize changes at image edges.";
            case "DENOISE" -> "Reduce noise and small variations in an image.";
            case "EQUALIZE" -> "Redistribute brightness levels to improve contrast.";
            case "PIXELATE" -> "Replace fine image details with larger pixel blocks.";
            case "VIGNETTE" -> "Darken the image toward its edges.";
            case "GLOW" -> "Add a soft glowing effect.";
            case "TILT_SHIFT" -> "Blur selected areas for a miniature-style depth effect.";
            case "ROUND_CORNERS" -> "Round the corners of an image with a selected radius.";
            case "PALETTE" -> "Extract representative colors from an image.";
            case "HISTOGRAM" -> "Display the distribution of image channel intensities.";
            case "PICK_COLOR" -> "Read the color at a specified pixel coordinate.";
            case "MERGE" -> "Combine images horizontally or vertically.";
            case "OVERLAY" -> "Place one image over another with adjustable opacity.";
            case "SPLIT" -> "Divide an image into a grid of separate tiles.";
            case "GRADIENT" -> "Generate an image transitioning between two colors.";
            case "RADIAL_GRADIENT" -> "Generate a circular transition between two colors.";
            case "RANDOM_BITMAP" -> "Generate images containing random pixels.";
            case "REMOVE_COLOR" -> "Make matching pixels transparent using a color tolerance.";
            case "CENSOR" -> "Pixelate a rectangular area of an image.";
            case "BLURRED_FRAME" -> "Fit an image inside a larger background made from its blurred copy.";
            case "BRIGHTNESS_CONTRAST" -> "Adjust brightness and contrast together.";
            case "HSL" -> "Change hue, saturation and lightness independently.";
            case "RGB_CHANNELS" -> "Separate red, green and blue channels into individual outputs.";
            case "EQUALIZE_AREA" -> "Equalize brightness levels within a rectangular region.";
            case "QR_CODE" -> "Create a QR code from text or a URL.";
            case "PRESET" -> "Apply a selected photo effect preset.";
            default -> u.getNote().isEmpty()?"Use this tool to process "+input.toLowerCase(Locale.ROOT)+" locally.":u.getNote();
        };
        switch(op){
            case "UPPERCASE" -> {input="hello";output="HELLO";}
            case "LOWERCASE" -> {input="HELLO";output="hello";}
            case "ROTATE" -> {input="Landscape";output="Rotated";t=3;}
            case "RESIZE" -> {input="1920 × 1080";output="960 × 540";t=5;}
            case "QR_CODE" -> {input="Text / URL";output="QR code";f=26;t=23;}
            case "GRAYSCALE" -> {input="Color";output="Gray";}
            case "SPLIT_PARTS","SPLIT_BYTES","SPLIT" -> {output="Parts / tiles";t=1;}
            case "MERGE","JOIN","OVERLAY" -> {input="A + B";output="Combined";f=2;}
            case "COLOR_BLEND" -> {input="Two colors";output="Blended";t=31;}
            case "PALETTE","PICK_COLOR" -> {output="Colors";t=31;}
            default -> {}
        }
        if(g.equals("Generators")||op.startsWith("RANDOM_")){input="Settings";f=13;}
        return new Info(description,input,output,f,t);
    }
    private static View sample(Main a,String label,int id,int color){
        var box=a.box(false);box.setGravity(Gravity.CENTER);
        var icon=new FrameLayout(a);icon.setBackground(a.round(color,16));
        icon.addView(new Glyph(a,id,Color.WHITE),new FrameLayout.LayoutParams(a.dp(34),a.dp(34),Gravity.CENTER));
        box.addView(icon,a.dp(68),a.dp(60));a.gap(box,7);
        var text=a.text(label,12,a.ink,true);text.setGravity(Gravity.CENTER);text.setMaxLines(2);
        box.addView(text,ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);return box;
    }
    static void show(Main a,String id,String name,Info detail,int color,Runnable open,Runnable onPinChange){
        var content=a.box(false);content.setBackgroundColor(a.bg);a.pad(content,18,16);
        var heading=a.text(name,21,a.ink,true);heading.setAccessibilityHeading(true);content.addView(heading);
        a.gap(content,14);
        var diagram=a.box(true);diagram.setGravity(Gravity.CENTER);
        diagram.addView(sample(a,detail.input,detail.from,color),a.weight());
        diagram.addView(new Glyph(a,14,a.accent),a.dp(25),a.dp(25));
        diagram.addView(sample(a,detail.output,detail.to,color),a.weight());
        content.addView(diagram);a.gap(content,16);
        var text=a.text(detail.description,16,a.ink,false);text.setLineSpacing(a.dp(4),1);content.addView(text);
        a.gap(content,16);
        var scroll=new ScrollView(a);scroll.addView(content);
        AlertDialog dialog=new AlertDialog.Builder(a).setView(scroll).create();
        boolean pinned=ToolUsage.pinned(a,id)>0;
        content.addView(a.button(pinned?"Unpin from Home":"Pin to Home",false,()->{
            ToolUsage.pin(a,id,!pinned);
            dialog.dismiss();
            onPinChange.run();
            Toast.makeText(a,pinned?"Removed from pinned tools":"Pinned to Home",Toast.LENGTH_SHORT).show();
        }),ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        a.gap(content,9);
        var buttons=a.box(true);buttons.addView(a.button("Close",false,dialog::dismiss),a.weight());a.gap(buttons,8);
        buttons.addView(a.button("Open tool",true,()->{dialog.dismiss();open.run();}),a.weight());
        content.addView(buttons);a.helpDialog=dialog;dialog.setOnDismissListener(d->{if(a.helpDialog==dialog)a.helpDialog=null;});
        dialog.show();dialog.getWindow().setLayout(Math.min(a.dp(440),a.getResources().getDisplayMetrics().widthPixels-a.dp(24)),ViewGroup.LayoutParams.WRAP_CONTENT);
    }
}

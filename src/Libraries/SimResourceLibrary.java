/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package Libraries;

import coppelia.CharWA;
import coppelia.IntW;
import coppelia.remoteApi;
import jade.core.Agent;

import java.nio.charset.StandardCharsets;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 *
 * @author Ricardo Silva Peres <ricardo.peres@uninova.pt>
 */
@SuppressWarnings("BusyWait")
public class SimResourceLibrary implements IResource {

    Agent myAgent;
    public remoteApi sim;
    public int clientID = -1;

    final long timeout = 30000;

    private String stationLocation;
    private String lastInspectionResult = "OK";
    
    @Override
    public void init(Agent a) {
        this.myAgent = a;
        this.stationLocation = myAgent.getLocalName();
        if(sim == null) sim = new remoteApi();
        sim = new remoteApi();
        int port = switch (myAgent.getLocalName()) {
            case "GlueStation1" -> 19997;
            case "GlueStation2" -> 19998;
            case "QualityControlStation1" -> 19999;
            case "QualityControlStation2" -> 20000;
            case "Operator" -> 20001;
            default -> 0;
        };
        clientID = sim.simxStart("127.0.0.1", port, true, true, 5000, 5);
        if (clientID != -1) {
            System.out.println(this.myAgent.getAID().getLocalName() + " initialized communication with the simulation.");            
        }
    }

    @Override
    public String[] getSkills() {
        String[] skills;
        switch (myAgent.getLocalName()) {
            case "GlueStation1":
                skills = new String[2];
                skills[0] = Utilities.Constants.SK_GLUE_TYPE_A;
                skills[1] = Utilities.Constants.SK_GLUE_TYPE_B;
                return skills;
            case "GlueStation2":
                skills = new String[2];
                skills[0] = Utilities.Constants.SK_GLUE_TYPE_A;
                skills[1] = Utilities.Constants.SK_GLUE_TYPE_C;
                return skills;
            case "QualityControlStation1", "QualityControlStation2":
                skills = new String[1];
                skills[0] = Utilities.Constants.SK_QUALITY_CHECK;
                return skills;
            case "Operator":
                skills = new String[2];
                skills[0] = Utilities.Constants.SK_PICK_UP;
                skills[1] = Utilities.Constants.SK_DROP;
                return skills;
        }
        return null;
    }
	
	@Override
    public boolean executeSkill(String skillID) {
        sim.simxSetStringSignal(clientID, myAgent.getLocalName(), new CharWA(skillID), remoteApi.simx_opmode_blocking);
        IntW opRes = new IntW(-1);
        long startTime = System.currentTimeMillis();
        while ((opRes.getValue() != 1) && (System.currentTimeMillis() - startTime < timeout)) {
            sim.simxGetIntegerSignal(clientID, myAgent.getLocalName(), opRes, remoteApi.simx_opmode_blocking);
            try {
                Thread.sleep(100);
            } catch (InterruptedException ex) {
                Logger.getLogger(SimResourceLibrary.class.getName()).log(Level.SEVERE, null, ex);
            }
        }
        sim.simxClearIntegerSignal(clientID, myAgent.getLocalName(), remoteApi.simx_opmode_blocking);

        if (skillID.equals(Utilities.Constants.SK_QUALITY_CHECK)) {
            lastInspectionResult = inspectProduct(); // "OK" or "NOK:cx,cy,w,h"
            System.out.println("[SimLib] Inspection result: " + lastInspectionResult);
        }

        return opRes.getValue() == 1;
    }

    @Override
    public String getLastInspectionResult() {
        return lastInspectionResult;
    }

    @Override
    public String inspectProduct() {
        try {
            String imagePath = getQualityImage();
            return callInspectionAPI(imagePath);
        } catch (Exception e) {
            System.err.println("[SimLib] Inspection API error: " + e.getMessage());
            return "OK"; // fail-safe
        }
    }

    /** Helper functions **/
    private String getQualityImage() {
        String imagesDir =  "C:/Users/tiago/OneDrive - FCT NOVA/SCRIM/SRCIM_Lab2/images/";
        if (stationLocation.equals("QualityControlStation1")) {
            return imagesDir + "QCS1_latest.jpg";
        } else {
            return imagesDir + "QCS2_latest.jpg";
        }
    }

    private String callInspectionAPI(String imagePath) throws Exception {
        // Build multipart POST to Flask/FastAPI endpoint
        java.net.URL url = new java.net.URL("http://localhost:5000/inspect");
        java.net.HttpURLConnection conn = (java.net.HttpURLConnection) url.openConnection();
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);

        String boundary = "----JavaBoundary" + System.currentTimeMillis();
        conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);

        java.io.File imageFile = new java.io.File(imagePath);
        try (java.io.OutputStream out = conn.getOutputStream();
             java.io.PrintWriter writer = new java.io.PrintWriter(new java.io.OutputStreamWriter(out, StandardCharsets.UTF_8),
             true)) {

            writer.append("--").append(boundary).append("\r\n");
            writer.append("Content-Disposition: form-data; name=\"file\"; filename=\"")
                    .append(imageFile.getName()).append("\"").append("\r\n");
            writer.append("Content-Type: image/jpeg").append("\r\n\r\n").flush();

            java.nio.file.Files.copy(imageFile.toPath(), out);
            out.flush();

            writer.append("\r\n").append("--").append(boundary).append("--").append("\r\n");
        }

        int status = conn.getResponseCode();
        if (status == 200) {
            java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(conn.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            // Expected JSON: {"result": "OK"} or {"result": "NOK", "cx": 120, "cy": 80, "w": 30, "h": 25}
            return parseInspectionResponse(sb.toString());
        }
        return "OK"; // fail-safe
    }

    private String parseInspectionResponse(String json) {
        // Check for NOK status
        if (!json.contains("\"status\": \"NOK\"") && !json.contains("\"status\":\"NOK\"")) {
            return "OK";
        }

        // Extract first defect's x_center and y_center from the defects array
        double cx = extractDouble(json, "x_center");
        double cy = extractDouble(json, "y_center");
        double imageWidth = extractDouble(json, "image_width");
        double imageHeight = extractDouble(json, "image_height");

        // Normalise to [0..1] range for the heuristic
        double cxNorm = (imageWidth > 0) ? cx / imageWidth : 0.5;
        double cyNorm = (imageHeight > 0) ? cy / imageHeight : 0.5;

        return "NOK:" + cxNorm + "," + cyNorm + "," + imageWidth + "," + imageHeight;
    }

    private double extractDouble(String json, String key) {
        int idx = json.indexOf("\"" + key + "\"");
        if (idx < 0) return 0;
        int colon = json.indexOf(":", idx);
        int comma = json.indexOf(",", colon);
        int brace = json.indexOf("}", colon);
        int end = (comma > 0 && comma < brace) ? comma : brace;
        return Double.parseDouble(json.substring(colon + 1, end).trim());
    }
}
